package com.cryptobot.service;

import com.cryptobot.model.ArbitrageOpportunity;
import com.cryptobot.model.PriceAlert;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * AlertManagerService — manages price alerts and arbitrage alert history.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>CRUD for user-defined PriceAlerts (target price crossings)</li>
 *   <li>Evaluating live prices against pending alerts each scheduler tick</li>
 *   <li>Storing and capping the arbitrage opportunity history (latest 200)</li>
 *   <li>Providing alert statistics for the dashboard</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertManagerService {

    private static final int MAX_ARBITRAGE_HISTORY = 200;

    /** Active price alerts */
    private final Map<String, PriceAlert> priceAlerts = new ConcurrentHashMap<>();

    /** Rolling history of detected arbitrage opportunities */
    private final Deque<ArbitrageOpportunity> arbitrageHistory = new ArrayDeque<>();

    // ── Price Alert CRUD ──────────────────────────────────────────────────────

    public PriceAlert createPriceAlert(String coinId, String symbol,
                                        BigDecimal targetPrice, PriceAlert.Direction direction,
                                        String note) {
        PriceAlert alert = PriceAlert.builder()
                .id(UUID.randomUUID().toString())
                .coinId(coinId)
                .symbol(symbol)
                .targetPrice(targetPrice)
                .direction(direction)
                .status(PriceAlert.Status.PENDING)
                .createdAt(Instant.now())
                .note(note)
                .build();

        priceAlerts.put(alert.getId(), alert);
        log.info("Alert created: {} {} {} ${}", symbol, direction, targetPrice, note);
        return alert;
    }

    public boolean cancelAlert(String alertId) {
        PriceAlert alert = priceAlerts.get(alertId);
        if (alert == null) return false;
        alert.setStatus(PriceAlert.Status.CANCELLED);
        return true;
    }

    public List<PriceAlert> getAllAlerts() {
        return new ArrayList<>(priceAlerts.values());
    }

    public List<PriceAlert> getPendingAlerts() {
        return priceAlerts.values().stream()
                .filter(a -> a.getStatus() == PriceAlert.Status.PENDING)
                .collect(Collectors.toList());
    }

    /**
     * Evaluates all pending alerts against the current price for a given coin.
     * Returns alerts that were just triggered.
     */
    public List<PriceAlert> evaluateAlerts(String coinId, BigDecimal currentPrice) {
        List<PriceAlert> triggered = new ArrayList<>();

        priceAlerts.values().stream()
                .filter(a -> a.getCoinId().equals(coinId))
                .filter(a -> a.getStatus() == PriceAlert.Status.PENDING)
                .forEach(alert -> {
                    boolean fires = switch (alert.getDirection()) {
                        case ABOVE -> currentPrice.compareTo(alert.getTargetPrice()) >= 0;
                        case BELOW -> currentPrice.compareTo(alert.getTargetPrice()) <= 0;
                    };

                    if (fires) {
                        alert.setStatus(PriceAlert.Status.TRIGGERED);
                        alert.setTriggerPrice(currentPrice);
                        alert.setTriggeredAt(Instant.now());
                        triggered.add(alert);
                        log.info("ALERT TRIGGERED: {} crossed {} ${} (current: ${})",
                                alert.getSymbol(), alert.getDirection(),
                                alert.getTargetPrice(), currentPrice);
                    }
                });

        return triggered;
    }

    // ── Arbitrage History ─────────────────────────────────────────────────────

    public synchronized void recordArbitrageOpportunities(List<ArbitrageOpportunity> opportunities) {
        for (ArbitrageOpportunity opp : opportunities) {
            arbitrageHistory.addFirst(opp);
            if (arbitrageHistory.size() > MAX_ARBITRAGE_HISTORY) {
                arbitrageHistory.removeLast();
            }
        }
    }

    public List<ArbitrageOpportunity> getRecentArbitrageOpportunities(int limit) {
        return arbitrageHistory.stream().limit(limit).collect(Collectors.toList());
    }

    public List<ArbitrageOpportunity> getOpportunitiesBySeverity(ArbitrageOpportunity.Severity severity) {
        return arbitrageHistory.stream()
                .filter(o -> o.getSeverity() == severity)
                .collect(Collectors.toList());
    }

    // ── Statistics ────────────────────────────────────────────────────────────

    public Map<String, Object> getAlertStats() {
        long pending   = priceAlerts.values().stream().filter(a -> a.getStatus() == PriceAlert.Status.PENDING).count();
        long triggered = priceAlerts.values().stream().filter(a -> a.getStatus() == PriceAlert.Status.TRIGGERED).count();

        Map<ArbitrageOpportunity.Severity, Long> arbBySeverity = arbitrageHistory.stream()
                .collect(Collectors.groupingBy(ArbitrageOpportunity::getSeverity, Collectors.counting()));

        return Map.of(
                "pendingAlerts",         pending,
                "triggeredAlerts",       triggered,
                "totalArbitrageDetected", (long) arbitrageHistory.size(),
                "arbBySeverity",         arbBySeverity
        );
    }
}
