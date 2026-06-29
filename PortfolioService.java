package com.cryptobot.service;

import com.cryptobot.model.CryptoPrice;
import com.cryptobot.model.PortfolioHolding;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * PortfolioService — manages the user's crypto holdings and refreshes valuations.
 *
 * <p>Holdings are stored in-memory (ConcurrentHashMap) keyed by coinId.
 * A default demo portfolio is pre-loaded for demonstration purposes.
 * In production, these would be persisted in a database.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioService {

    private final CoinGeckoApiClient coinGeckoApiClient;

    /** In-memory portfolio store: coinId → holding */
    private final Map<String, PortfolioHolding> holdings = new ConcurrentHashMap<>();

    // Pre-load a demo portfolio on construction
    {
        addHolding("bitcoin",   "BTC", new BigDecimal("0.5"),   new BigDecimal("42000"));
        addHolding("ethereum",  "ETH", new BigDecimal("3.0"),   new BigDecimal("2200"));
        addHolding("solana",    "SOL", new BigDecimal("20.0"),  new BigDecimal("95"));
        addHolding("cardano",   "ADA", new BigDecimal("500.0"), new BigDecimal("0.45"));
        addHolding("chainlink", "LINK",new BigDecimal("50.0"),  new BigDecimal("14"));
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Adds or replaces a holding. Pass avgBuyPriceUsd = null to skip PnL calculation.
     */
    public PortfolioHolding addHolding(String coinId, String symbol,
                                        BigDecimal quantity, BigDecimal avgBuyPriceUsd) {
        PortfolioHolding h = PortfolioHolding.builder()
                .coinId(coinId)
                .symbol(symbol)
                .quantity(quantity)
                .avgBuyPriceUsd(avgBuyPriceUsd)
                .addedAt(Instant.now())
                .build();
        holdings.put(coinId, h);
        log.info("Portfolio: added {} {} @ avg ${}", quantity, symbol, avgBuyPriceUsd);
        return h;
    }

    /** Removes a holding. Returns true if it existed. */
    public boolean removeHolding(String coinId) {
        return holdings.remove(coinId) != null;
    }

    /**
     * Returns all holdings with fresh valuations from CoinGecko.
     * Also computes allocation percentages across the whole portfolio.
     */
    public List<PortfolioHolding> getRefreshedPortfolio() {
        if (holdings.isEmpty()) return Collections.emptyList();

        List<String> coinIds = new ArrayList<>(holdings.keySet());

        // Fetch live prices
        Map<String, Map<String, BigDecimal>> prices = coinGeckoApiClient.getSimplePrices(coinIds);

        // Refresh each holding
        holdings.forEach((coinId, holding) -> {
            Map<String, BigDecimal> currencyMap = prices.get(coinId);
            if (currencyMap == null) return;

            BigDecimal usdPrice = currencyMap.get("usd");
            if (usdPrice == null) return;

            CryptoPrice snapshot = CryptoPrice.builder()
                    .id(coinId)
                    .symbol(holding.getSymbol())
                    .currentPriceUsd(usdPrice)
                    .priceEur(currencyMap.get("eur"))
                    .priceInr(currencyMap.get("inr"))
                    .priceBtc(currencyMap.get("btc"))
                    .priceEth(currencyMap.get("eth"))
                    .multiCurrencyPrices(currencyMap)
                    .fetchedAt(Instant.now())
                    .build();

            holding.refreshValuation(snapshot);
        });

        List<PortfolioHolding> result = new ArrayList<>(holdings.values());

        // Compute allocation percentages
        BigDecimal totalValue = result.stream()
                .map(h -> h.getCurrentValueUsd() != null ? h.getCurrentValueUsd() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (totalValue.compareTo(BigDecimal.ZERO) > 0) {
            result.forEach(h -> {
                if (h.getCurrentValueUsd() != null) {
                    h.setAllocationPercent(
                            h.getCurrentValueUsd()
                             .divide(totalValue, 6, RoundingMode.HALF_UP)
                             .multiply(BigDecimal.valueOf(100))
                             .setScale(2, RoundingMode.HALF_UP)
                    );
                }
            });
        }

        result.sort(Comparator.comparing(
                h -> h.getCurrentValueUsd() != null ? h.getCurrentValueUsd() : BigDecimal.ZERO,
                Comparator.reverseOrder()
        ));

        return result;
    }

    /** Returns total portfolio value in USD. */
    public BigDecimal getTotalValueUsd() {
        return getRefreshedPortfolio().stream()
                .map(h -> h.getCurrentValueUsd() != null ? h.getCurrentValueUsd() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Returns a snapshot of coin IDs currently tracked. */
    public Set<String> getTrackedCoinIds() {
        return Collections.unmodifiableSet(holdings.keySet());
    }

    /** Returns all raw holdings (without refreshing). */
    public Map<String, PortfolioHolding> getRawHoldings() {
        return Collections.unmodifiableMap(holdings);
    }
}
