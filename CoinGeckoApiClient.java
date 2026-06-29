package com.cryptobot.service;

import com.cryptobot.model.CryptoPrice;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * CoinGeckoApiClient — wraps CoinGecko's public REST API (v3).
 *
 * <p>Endpoints used:
 * <ul>
 *   <li>GET /coins/markets  — paginated market data with multi-field sorting</li>
 *   <li>GET /simple/price   — lightweight multi-coin, multi-currency prices</li>
 *   <li>GET /coins/{id}     — detailed single-coin data</li>
 *   <li>GET /ping           — health check</li>
 * </ul>
 *
 * <p>Rate limiting: CoinGecko free tier allows ~30 calls/min.
 * Spring Cache (Caffeine) ensures we don't hammer the API.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CoinGeckoApiClient {

    private static final String BASE_URL = "https://api.coingecko.com/api/v3";
    private static final String[] SUPPORTED_CURRENCIES = {"usd", "eur", "inr", "btc", "eth"};

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Fetches top N coins by market cap with full market data.
     * Results cached for 60 seconds to respect CoinGecko rate limits.
     */
    @Cacheable(value = "marketData", key = "#limit")
    public List<CryptoPrice> getTopCoins(int limit) {
        String url = UriComponentsBuilder.fromHttpUrl(BASE_URL + "/coins/markets")
                .queryParam("vs_currency", "usd")
                .queryParam("order", "market_cap_desc")
                .queryParam("per_page", limit)
                .queryParam("page", 1)
                .queryParam("sparkline", false)
                .queryParam("price_change_percentage", "24h")
                .toUriString();

        try {
            String json = get(url);
            JsonNode root = objectMapper.readTree(json);
            List<CryptoPrice> prices = new ArrayList<>();

            for (JsonNode node : root) {
                CryptoPrice price = CryptoPrice.builder()
                        .id(node.path("id").asText())
                        .name(node.path("name").asText())
                        .symbol(node.path("symbol").asText().toUpperCase())
                        .currentPriceUsd(asBigDecimal(node, "current_price"))
                        .priceChangePercent24h(asBigDecimal(node, "price_change_percentage_24h"))
                        .totalVolume(asBigDecimal(node, "total_volume"))
                        .marketCap(asBigDecimal(node, "market_cap"))
                        .allTimeHigh(asBigDecimal(node, "ath"))
                        .fetchedAt(Instant.now())
                        .build();
                prices.add(price);
            }

            log.info("Fetched {} coins from CoinGecko /coins/markets", prices.size());
            return prices;

        } catch (Exception e) {
            log.error("Failed to fetch top coins from CoinGecko: {}", e.getMessage());
            throw new RuntimeException("CoinGecko API unavailable", e);
        }
    }

    /**
     * Fetches prices for specific coin IDs across all supported currencies.
     * Returns a map: coinId → currency → price.
     */
    @Cacheable(value = "simplePrices", key = "#coinIds.toString()")
    public Map<String, Map<String, BigDecimal>> getSimplePrices(List<String> coinIds) {
        String ids = String.join(",", coinIds);
        String vsCurrencies = String.join(",", SUPPORTED_CURRENCIES);

        String url = UriComponentsBuilder.fromHttpUrl(BASE_URL + "/simple/price")
                .queryParam("ids", ids)
                .queryParam("vs_currencies", vsCurrencies)
                .queryParam("include_24hr_change", true)
                .toUriString();

        try {
            String json = get(url);
            JsonNode root = objectMapper.readTree(json);

            Map<String, Map<String, BigDecimal>> result = new LinkedHashMap<>();
            root.fields().forEachRemaining(entry -> {
                Map<String, BigDecimal> currencyMap = new LinkedHashMap<>();
                entry.getValue().fields().forEachRemaining(curr ->
                        currencyMap.put(curr.getKey(), new BigDecimal(curr.getValue().asText("0")))
                );
                result.put(entry.getKey(), currencyMap);
            });

            log.debug("Simple prices fetched for {} coins", result.size());
            return result;

        } catch (Exception e) {
            log.error("Failed to fetch simple prices: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    /**
     * Fetches full detail for a single coin (description, links, social data).
     */
    public Optional<JsonNode> getCoinDetail(String coinId) {
        String url = BASE_URL + "/coins/" + coinId
                + "?localization=false&tickers=true&market_data=true&community_data=false&developer_data=false";

        try {
            String json = get(url);
            return Optional.of(objectMapper.readTree(json));
        } catch (Exception e) {
            log.warn("Could not fetch detail for coin {}: {}", coinId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Fetches ticker data (exchange prices) for a coin from CoinGecko.
     * This is the primary source for real cross-exchange price comparison.
     */
    public Optional<JsonNode> getCoinTickers(String coinId) {
        String url = BASE_URL + "/coins/" + coinId + "/tickers?include_exchange_logo=false&depth=false";
        try {
            String json = get(url);
            return Optional.of(objectMapper.readTree(json));
        } catch (Exception e) {
            log.warn("Could not fetch tickers for {}: {}", coinId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Pings CoinGecko to check API health.
     */
    public boolean isApiHealthy() {
        try {
            String response = get(BASE_URL + "/ping");
            return response.contains("gecko_says");
        } catch (Exception e) {
            return false;
        }
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private String get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Accept", "application/json")
                .header("User-Agent", "CryptoArbitrageTracker/1.0")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 429) {
            log.warn("CoinGecko rate limit hit — backing off 2s");
            Thread.sleep(2000);
            return get(url); // single retry
        }

        if (response.statusCode() != 200) {
            throw new RuntimeException("HTTP " + response.statusCode() + " from CoinGecko: " + url);
        }

        return response.body();
    }

    private BigDecimal asBigDecimal(JsonNode node, String field) {
        JsonNode n = node.path(field);
        if (n.isNull() || n.isMissingNode()) return BigDecimal.ZERO;
        return new BigDecimal(n.asText("0"));
    }
}
