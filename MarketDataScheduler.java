package com.cryptobot.service;

import com.cryptobot.model.ArbitrageOpportunity;
import com.cryptobot.model.CryptoPrice;
import com.cryptobot.model.ExchangePrice;
import com.cryptobot.websocket.LiveUpdateBroadcaster;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * MarketDataScheduler — orchestrates all periodic tasks.
 *
 * <p>Task schedule:
 * <ul>
 *   <li>Every 30s  — fetch top-20 market prices from CoinGecko</li>
 *   <li>Every 15s  — run arbitrage detection scan across all tracked coins</li>
 *   <li>Every 60s  — refresh portfolio valuations and push to WebSocket</li>
 *   <li>Every 5min — check API health and log diagnostics</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MarketDataScheduler {

    private final CoinGeckoApiClient    coinGeckoApiClient;
    private final ExchangeSimulatorService exchangeSimulator;
    private final ArbitrageDetectionEngine arbitrageEngine;
    private final AlertManagerService   alertManager;
    private final PortfolioService      portfolioService;
    private final LiveUpdateBroadcaster broadcaster;

    /** Latest market snapshot, shared across the app */
    private volatile List<CryptoPrice> latestMarketData = List.of();

    /** Latest per-coin exchange prices */
    private volatile Map<String, List<ExchangePrice>> latestExchangePrices = new HashMap<>();

    private final AtomicInteger cycleCount = new AtomicInteger(0);

    // ── Scheduled Tasks ───────────────────────────────────────────────────────

    /**
     * Fetches top 20 coins from CoinGecko and caches the result.
     * Triggers immediately on startup (initialDelay=0), then every 30s.
     */
    @Scheduled(initialDelay = 500, fixedDelay = 30_000)
    public void refreshMarketData() {
        try {
            List<CryptoPrice> prices = coinGeckoApiClient.getTopCoins(20);
            latestMarketData = prices;
            log.debug("[Scheduler] Market data refreshed — {} coins", prices.size());

            // Check price alerts for portfolio coins
            prices.forEach(price -> {
                List<var> triggered = alertManager.evaluateAlerts(
                        price.getId(), price.getCurrentPriceUsd());
                if (!triggered.isEmpty()) {
                    broadcaster.broadcastAlertTriggered(triggered);
                }
            });

            broadcaster.broadcastMarketData(prices);

        } catch (Exception e) {
            log.error("[Scheduler] Market data refresh failed: {}", e.getMessage());
        }
    }

    /**
     * Runs arbitrage detection across portfolio coins + top-10 market coins.
     */
    @Scheduled(initialDelay = 2_000, fixedDelay = 15_000)
    public void runArbitrageScan() {
        try {
            int cycle = cycleCount.incrementAndGet();
            log.debug("[Scheduler] Arbitrage scan #{}", cycle);

            // Collect all coins to scan: portfolio + top market coins
            List<CryptoPrice> scanTargets = latestMarketData.isEmpty()
                    ? coinGeckoApiClient.getTopCoins(10)
                    : latestMarketData.stream().limit(10).collect(Collectors.toList());

            Map<String, List<ExchangePrice>> exchangePricesMap = new HashMap<>();
            List<ArbitrageOpportunity> allOpportunities = new java.util.ArrayList<>();

            for (CryptoPrice coin : scanTargets) {
                if (coin.getCurrentPriceUsd() == null ||
                    coin.getCurrentPriceUsd().compareTo(java.math.BigDecimal.ZERO) == 0) continue;

                // Generate simulated exchange prices around the CoinGecko reference
                List<ExchangePrice> exchangePrices = exchangeSimulator.simulateExchangePrices(
                        coin.getId(), coin.getSymbol(), coin.getCurrentPriceUsd());

                exchangePricesMap.put(coin.getId(), exchangePrices);

                // Run arbitrage detection
                List<ArbitrageOpportunity> opportunities = arbitrageEngine.detect(
                        coin.getId(), coin.getSymbol(), exchangePrices);

                allOpportunities.addAll(opportunities);
            }

            latestExchangePrices = exchangePricesMap;

            // Record and broadcast
            if (!allOpportunities.isEmpty()) {
                alertManager.recordArbitrageOpportunities(allOpportunities);
                broadcaster.broadcastArbitrageOpportunities(allOpportunities);
                log.info("[Scheduler] Broadcast {} arbitrage opportunities", allOpportunities.size());
            }

        } catch (Exception e) {
            log.error("[Scheduler] Arbitrage scan failed: {}", e.getMessage());
        }
    }

    /**
     * Refreshes portfolio valuations and broadcasts to connected clients.
     */
    @Scheduled(initialDelay = 3_000, fixedDelay = 60_000)
    public void refreshPortfolio() {
        try {
            var holdings = portfolioService.getRefreshedPortfolio();
            broadcaster.broadcastPortfolioUpdate(holdings);
            log.debug("[Scheduler] Portfolio refreshed — {} holdings", holdings.size());
        } catch (Exception e) {
            log.error("[Scheduler] Portfolio refresh failed: {}", e.getMessage());
        }
    }

    /**
     * Periodic health check and diagnostic log.
     */
    @Scheduled(fixedDelay = 300_000)
    public void healthCheck() {
        boolean apiHealthy = coinGeckoApiClient.isApiHealthy();
        log.info("[Health] CoinGecko API: {} | Coins tracked: {} | Arb cycles: {}",
                apiHealthy ? "OK" : "DEGRADED",
                latestMarketData.size(),
                cycleCount.get());
    }

    // ── Accessors for Controllers ─────────────────────────────────────────────

    public List<CryptoPrice> getLatestMarketData() { return latestMarketData; }

    public Map<String, List<ExchangePrice>> getLatestExchangePrices() { return latestExchangePrices; }
}
