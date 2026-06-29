package com.cryptobot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * CryptoArbitrageApplication — Main entry point for the Crypto Portfolio Tracker
 * and Multi-Exchange Arbitrage Detection Engine.
 *
 * <p>Features:
 * <ul>
 *   <li>Live price feeds from CoinGecko REST API</li>
 *   <li>Multi-currency portfolio valuation (USD, EUR, INR, BTC, ETH)</li>
 *   <li>Real-time arbitrage opportunity detection across simulated exchanges</li>
 *   <li>Configurable alert thresholds with severity levels</li>
 *   <li>WebSocket push notifications for live UI updates</li>
 *   <li>Circuit-breaker pattern for resilient external API calls</li>
 * </ul>
 */
@SpringBootApplication
@EnableScheduling
@EnableCaching
public class CryptoArbitrageApplication {

    public static void main(String[] args) {
        SpringApplication.run(CryptoArbitrageApplication.class, args);
    }
}
