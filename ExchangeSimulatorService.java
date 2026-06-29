package com.cryptobot.service;

import com.cryptobot.model.ExchangePrice;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.math3.distribution.NormalDistribution;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/**
 * ExchangeSimulatorService — models realistic per-exchange price variance.
 *
 * <p>In a production system these prices would be fetched directly from each
 * exchange's public WebSocket or REST feed. Here we apply Gaussian noise around
 * the CoinGecko reference price to model the micro-discrepancies that arise from
 * latency, liquidity depth, fee structures, and order-book imbalances.
 *
 * <p>Each exchange has a distinct personality:
 * <ul>
 *   <li><b>Binance</b>  — lowest fees, highest liquidity, tightest spread (±0.03%)</li>
 *   <li><b>Coinbase</b> — US-regulated premium, slightly wider spread (±0.08%)</li>
 *   <li><b>Kraken</b>   — European liquidity, moderate variance (±0.06%)</li>
 *   <li><b>OKX</b>      — Asia-Pacific skew, higher variance (±0.10%)</li>
 *   <li><b>Bybit</b>    — derivatives-first, volume spikes (±0.12%)</li>
 *   <li><b>KuCoin</b>   — long-tail altcoin liquidity, widest spread (±0.15%)</li>
 * </ul>
 */
@Slf4j
@Service
public class ExchangeSimulatorService {

    /** Canonical exchange configurations */
    public static final List<ExchangeConfig> EXCHANGES = List.of(
            new ExchangeConfig("Binance",  0.0003, new BigDecimal("0.001"),  new BigDecimal("0.001"),  95),
            new ExchangeConfig("Coinbase", 0.0008, new BigDecimal("0.004"),  new BigDecimal("0.006"),  88),
            new ExchangeConfig("Kraken",   0.0006, new BigDecimal("0.0016"), new BigDecimal("0.0026"), 82),
            new ExchangeConfig("OKX",      0.0010, new BigDecimal("0.0008"), new BigDecimal("0.001"),  80),
            new ExchangeConfig("Bybit",    0.0012, new BigDecimal("0.001"),  new BigDecimal("0.001"),  75),
            new ExchangeConfig("KuCoin",   0.0015, new BigDecimal("0.001"),  new BigDecimal("0.001"),  70)
    );

    private final Random random = new Random();

    /**
     * Generates realistic exchange-specific prices for a coin given its reference price.
     *
     * @param coinId       CoinGecko coin identifier
     * @param symbol       Display symbol
     * @param referencePrice CoinGecko aggregated mid-market price
     * @return one ExchangePrice per simulated exchange
     */
    public List<ExchangePrice> simulateExchangePrices(String coinId, String symbol,
                                                       BigDecimal referencePrice) {
        List<ExchangePrice> prices = new ArrayList<>();

        for (ExchangeConfig cfg : EXCHANGES) {
            NormalDistribution dist = new NormalDistribution(0, cfg.stdDevFraction());
            double noise = dist.sample();

            // Clamp to ±3σ to avoid extreme outliers
            noise = Math.max(-3 * cfg.stdDevFraction(), Math.min(3 * cfg.stdDevFraction(), noise));

            BigDecimal mid = referencePrice.multiply(
                    BigDecimal.ONE.add(BigDecimal.valueOf(noise))
            ).setScale(8, RoundingMode.HALF_UP);

            // Simulate bid-ask spread (half-spread on each side)
            double halfSpreadFraction = cfg.stdDevFraction() * 0.4;
            BigDecimal halfSpread = mid.multiply(BigDecimal.valueOf(halfSpreadFraction));
            BigDecimal bid = mid.subtract(halfSpread).setScale(8, RoundingMode.HALF_UP);
            BigDecimal ask = mid.add(halfSpread).setScale(8, RoundingMode.HALF_UP);

            BigDecimal spreadPct = ask.subtract(bid)
                    .divide(mid, 8, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100));

            // Volume proportional to liquidity score with random daily variance
            BigDecimal baseVolume = referencePrice.multiply(BigDecimal.valueOf(
                    cfg.liquidityScore() * 1000L * (0.8 + random.nextDouble() * 0.4)
            )).setScale(0, RoundingMode.HALF_UP);

            prices.add(ExchangePrice.builder()
                    .exchange(cfg.name())
                    .coinId(coinId)
                    .symbol(symbol)
                    .price(mid)
                    .bid(bid)
                    .ask(ask)
                    .spreadPercent(spreadPct)
                    .volume24h(baseVolume)
                    .makerFeeRate(cfg.makerFee())
                    .takerFeeRate(cfg.takerFee())
                    .liquidityScore(cfg.liquidityScore())
                    .updatedAt(Instant.now())
                    .online(true)
                    .build());
        }

        return prices;
    }

    /** Immutable exchange configuration record. */
    public record ExchangeConfig(
            String name,
            double stdDevFraction,
            BigDecimal makerFee,
            BigDecimal takerFee,
            int liquidityScore
    ) {}
}
