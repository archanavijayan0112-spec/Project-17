package com.cryptobot.service;

import com.cryptobot.model.ArbitrageOpportunity;
import com.cryptobot.model.ExchangePrice;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * ArbitrageDetectionEngine — the core algorithmic engine.
 *
 * <p>Algorithm:
 * <ol>
 *   <li>For each coin, collect exchange prices (bid/ask from each venue).</li>
 *   <li>Find the highest BID (where we can sell) and lowest ASK (where we can buy).</li>
 *   <li>Compute gross spread and subtract round-trip fees (taker on both legs).</li>
 *   <li>If net profit ≥ configured threshold, emit an ArbitrageOpportunity.</li>
 *   <li>Estimate a viability window based on exchange liquidity scores.</li>
 * </ol>
 *
 * <p>Only liquid exchanges are considered (liquidityScore ≥ 70).
 * Opportunities below MIN_PROFIT_THRESHOLD are filtered to reduce noise.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArbitrageDetectionEngine {

    /** Minimum net profit % to surface an opportunity */
    private static final BigDecimal MIN_PROFIT_THRESHOLD = new BigDecimal("0.15");

    /** Notional trade size for estimated profit calculation */
    private static final BigDecimal NOTIONAL_TRADE_USD = new BigDecimal("10000");

    /**
     * Scans exchange prices for a single coin and returns all valid arbitrage opportunities.
     *
     * @param coinId         CoinGecko coin identifier
     * @param symbol         Display symbol
     * @param exchangePrices List of per-exchange price snapshots
     * @return sorted list of opportunities (highest profit first)
     */
    public List<ArbitrageOpportunity> detect(String coinId, String symbol,
                                              List<ExchangePrice> exchangePrices) {

        List<ExchangePrice> liquid = exchangePrices.stream()
                .filter(ExchangePrice::isOnline)
                .filter(e -> e.getLiquidityScore() >= 70)
                .collect(Collectors.toList());

        if (liquid.size() < 2) return Collections.emptyList();

        List<ArbitrageOpportunity> opportunities = new ArrayList<>();

        // Evaluate all ordered pairs (buy from A, sell on B)
        for (int i = 0; i < liquid.size(); i++) {
            for (int j = 0; j < liquid.size(); j++) {
                if (i == j) continue;

                ExchangePrice buyVenue  = liquid.get(i);  // buy at ASK price
                ExchangePrice sellVenue = liquid.get(j);  // sell at BID price

                BigDecimal buyPrice  = buyVenue.getAsk();
                BigDecimal sellPrice = sellVenue.getBid();

                if (buyPrice == null || sellPrice == null ||
                    buyPrice.compareTo(BigDecimal.ZERO) == 0) continue;

                // Gross spread
                BigDecimal grossSpread = sellPrice.subtract(buyPrice);
                if (grossSpread.compareTo(BigDecimal.ZERO) <= 0) continue;

                // Round-trip fee cost
                BigDecimal buyFee  = buyPrice.multiply(buyVenue.getTakerFeeRate());
                BigDecimal sellFee = sellPrice.multiply(sellVenue.getTakerFeeRate());
                BigDecimal totalFees = buyFee.add(sellFee);

                // Net profit per unit
                BigDecimal netProfitPerUnit = grossSpread.subtract(totalFees);
                if (netProfitPerUnit.compareTo(BigDecimal.ZERO) <= 0) continue;

                // Net profit percent (relative to buy price)
                BigDecimal netProfitPercent = netProfitPerUnit
                        .divide(buyPrice, 8, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100))
                        .setScale(4, RoundingMode.HALF_UP);

                if (netProfitPercent.compareTo(MIN_PROFIT_THRESHOLD) < 0) continue;

                // Estimated profit on a $10,000 notional trade
                BigDecimal unitsFor10k = NOTIONAL_TRADE_USD.divide(buyPrice, 8, RoundingMode.HALF_UP);
                BigDecimal estimatedProfit = unitsFor10k.multiply(netProfitPerUnit)
                        .setScale(2, RoundingMode.HALF_UP);

                // Viability window: lower liquidity → shorter window
                int avgLiquidity = (buyVenue.getLiquidityScore() + sellVenue.getLiquidityScore()) / 2;
                int windowSeconds = estimateWindow(netProfitPercent.doubleValue(), avgLiquidity);

                ArbitrageOpportunity opp = ArbitrageOpportunity.builder()
                        .id(UUID.randomUUID().toString())
                        .coinId(coinId)
                        .symbol(symbol)
                        .buyExchange(buyVenue.getExchange())
                        .buyPrice(buyPrice.setScale(6, RoundingMode.HALF_UP))
                        .sellExchange(sellVenue.getExchange())
                        .sellPrice(sellPrice.setScale(6, RoundingMode.HALF_UP))
                        .spreadUsd(grossSpread.setScale(6, RoundingMode.HALF_UP))
                        .profitPercent(netProfitPercent)
                        .netProfitPerUnit(netProfitPerUnit.setScale(6, RoundingMode.HALF_UP))
                        .estimatedProfit10k(estimatedProfit)
                        .severity(ArbitrageOpportunity.classifySeverity(netProfitPercent))
                        .estimatedWindowSeconds(windowSeconds)
                        .detectedAt(Instant.now())
                        .active(true)
                        .build();

                opportunities.add(opp);
            }
        }

        // Sort by profit descending
        opportunities.sort(Comparator.comparing(ArbitrageOpportunity::getProfitPercent).reversed());

        if (!opportunities.isEmpty()) {
            log.info("[Arbitrage] {} — {} opportunities detected (best: {}%)",
                    symbol, opportunities.size(),
                    opportunities.get(0).getProfitPercent());
        }

        return opportunities;
    }

    /**
     * Estimates how many seconds an arbitrage window is likely to remain open.
     *
     * <p>High-profit opportunities attract more bots and close faster.
     * Low-liquidity exchanges are slower to self-correct.
     *
     * @param profitPct     net profit percentage
     * @param liquidityScore average liquidity score of the two venues
     * @return estimated seconds the window will remain
     */
    private int estimateWindow(double profitPct, int liquidityScore) {
        // Base window: ~120s for liquid exchanges, ~300s for illiquid
        double baseSeconds = 300 - (liquidityScore * 1.8);

        // Higher profit → faster arbitrageurs → shorter window
        double profitDecay = Math.max(0.2, 1.0 - (profitPct * 0.3));

        return (int) Math.max(10, baseSeconds * profitDecay);
    }
}
