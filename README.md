# Project-17
Cryptocurrency Portfolio Tracker &amp; Arbitrage Bot
[Uploading README.md…]()
# ⚡ CryptoArb — Cryptocurrency Portfolio Tracker & Arbitrage Detection Engine

![Java](https://img.shields.io/badge/Java-17-orange?style=flat-square&logo=java)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.2-brightgreen?style=flat-square&logo=spring)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)
![Build](https://img.shields.io/badge/Build-Maven-red?style=flat-square&logo=apachemaven)

A production-grade Java/Spring Boot application that fetches **live cryptocurrency prices from CoinGecko**, tracks a multi-currency portfolio, and runs a continuous **algorithmic arbitrage detection engine** across six simulated exchanges — broadcasting results in real time over WebSocket.

---

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────┐
│                      Spring Boot Application                 │
│                                                             │
│  ┌──────────────┐    ┌─────────────────┐   ┌────────────┐  │
│  │ CoinGecko    │───▶│ MarketData      │──▶│ Arbitrage  │  │
│  │ API Client   │    │ Scheduler       │   │ Engine     │  │
│  └──────────────┘    └────────┬────────┘   └─────┬──────┘  │
│                               │                  │         │
│  ┌──────────────┐    ┌────────▼────────┐   ┌─────▼──────┐  │
│  │ Exchange     │    │ Portfolio       │   │ Alert      │  │
│  │ Simulator    │    │ Service         │   │ Manager    │  │
│  └──────────────┘    └────────┬────────┘   └─────┬──────┘  │
│                               │                  │         │
│                      ┌────────▼──────────────────▼──────┐  │
│                      │    WebSocket Broadcaster (STOMP)  │  │
│                      └───────────────────────────────────┘  │
│                                         │                   │
│                      ┌──────────────────▼────────────────┐  │
│                      │   REST API  /api/v1/*              │  │
│                      └────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
```

---

## Features

### Live Market Data
- Pulls **top 20 cryptocurrencies** from [CoinGecko's public REST API](https://www.coingecko.com/en/api) every 30 seconds
- Multi-currency valuation: **USD · EUR · INR · BTC · ETH**
- Caffeine in-memory cache prevents rate-limit exhaustion (60s TTL for heavy endpoints)
- Circuit-breaker retry on HTTP 429 responses

### Portfolio Tracker
- Track arbitrary coin holdings with **quantity** and **average buy price**
- Live **unrealised P&L** calculation (USD amount + percentage)
- **Portfolio allocation** percentages across all holdings
- Pre-loaded demo portfolio: BTC · ETH · SOL · ADA · LINK

### Arbitrage Detection Engine
- Models **6 exchanges**: Binance · Coinbase · Kraken · OKX · Bybit · KuCoin
- Each exchange gets statistically realistic price variance using **Gaussian noise** (modelling latency, order-book depth, liquidity)
- Algorithm evaluates all ordered pairs **(buy on A, sell on B)** accounting for:
  - Taker fees on both legs
  - Bid/ask spread on each venue
  - Liquidity score filtering (illiquid venues excluded)
- Results classified by severity: **LOW / MEDIUM / HIGH / CRITICAL**
- Estimates **viability window** before the opportunity closes
- Calculates **estimated profit for $10,000 notional trade**

### Alerting System
- Create **price alerts** (ABOVE / BELOW target) for any tracked coin
- Alerts evaluated every 30s against live CoinGecko prices
- Alert history with status tracking (PENDING → TRIGGERED / CANCELLED)
- Arbitrage opportunity history: rolling buffer of last 200 detections

### Real-Time WebSocket Feed
- STOMP over SockJS at `ws://localhost:8080/ws`
- Topics: `/topic/market` · `/topic/arbitrage` · `/topic/portfolio` · `/topic/alerts`
- All scheduler ticks broadcast automatically to connected clients

---

## Tech Stack

| Layer           | Technology                        |
|-----------------|-----------------------------------|
| Language        | Java 17                           |
| Framework       | Spring Boot 3.2                   |
| Build           | Maven                             |
| Real-time       | Spring WebSocket (STOMP/SockJS)   |
| Caching         | Caffeine via Spring Cache         |
| Math/Stats      | Apache Commons Math 3 (Gaussian)  |
| Resilience      | Resilience4j (circuit breaker)    |
| Metrics         | Micrometer + Spring Actuator      |
| Serialisation   | Jackson + JavaTimeModule          |
| Testing         | JUnit 5 + AssertJ + Mockito       |
| HTTP Client     | Java 11 `java.net.http.HttpClient`|

---

## Quick Start

### Prerequisites
- Java 17+
- Maven 3.8+

### Run

```bash
git clone https://github.com/yourusername/crypto-arbitrage-tracker.git
cd crypto-arbitrage-tracker
mvn spring-boot:run
```

The app starts on `http://localhost:8080`. On startup it immediately fetches live prices and begins the arbitrage scan cycle.

### Build JAR

```bash
mvn clean package -DskipTests
java -jar target/crypto-arbitrage-tracker-1.0.0.jar
```

---

## REST API Reference

### Market

| Method | Endpoint                          | Description                          |
|--------|-----------------------------------|--------------------------------------|
| GET    | `/api/v1/market`                  | Top 20 coins with live prices        |
| GET    | `/api/v1/market/exchanges`        | Per-exchange prices for all coins    |
| GET    | `/api/v1/market/exchanges/{coinId}` | Per-exchange prices for one coin   |

### Portfolio

| Method | Endpoint                      | Description                       |
|--------|-------------------------------|-----------------------------------|
| GET    | `/api/v1/portfolio`           | All holdings with live valuations |
| GET    | `/api/v1/portfolio/summary`   | Total value, PnL, allocation      |
| POST   | `/api/v1/portfolio`           | Add a holding                     |
| DELETE | `/api/v1/portfolio/{coinId}`  | Remove a holding                  |

**Add holding request body:**
```json
{
  "coinId": "solana",
  "symbol": "SOL",
  "quantity": 10.5,
  "avgBuyPriceUsd": 120.00
}
```

### Arbitrage

| Method | Endpoint                          | Description                                  |
|--------|-----------------------------------|----------------------------------------------|
| GET    | `/api/v1/arbitrage`               | Recent opportunities (default last 50)       |
| GET    | `/api/v1/arbitrage/scan/{coinId}` | On-demand scan for a coin                    |

### Alerts

| Method | Endpoint              | Description               |
|--------|-----------------------|---------------------------|
| GET    | `/api/v1/alerts`      | All price alerts          |
| POST   | `/api/v1/alerts`      | Create a price alert      |
| DELETE | `/api/v1/alerts/{id}` | Cancel an alert           |

**Create alert request body:**
```json
{
  "coinId": "bitcoin",
  "symbol": "BTC",
  "targetPrice": 70000,
  "direction": "ABOVE",
  "note": "ATH breakout trigger"
}
```

### Utility

| Method | Endpoint        | Description                   |
|--------|-----------------|-------------------------------|
| GET    | `/api/v1/stats` | Dashboard statistics          |
| GET    | `/api/v1/health`| Application health check      |

---

## WebSocket Usage

Connect with any STOMP client (e.g., `@stomp/stompjs` in JS):

```javascript
const client = new Client({ brokerURL: 'ws://localhost:8080/ws' });

client.onConnect = () => {
  // Live market prices every 30s
  client.subscribe('/topic/market', msg => {
    const { data } = JSON.parse(msg.body);
    console.log('Market update:', data);
  });

  // Arbitrage opportunities every 15s
  client.subscribe('/topic/arbitrage', msg => {
    const { data } = JSON.parse(msg.body);
    data.forEach(opp => {
      console.log(`${opp.symbol}: buy ${opp.buyExchange} @ $${opp.buyPrice} → sell ${opp.sellExchange} @ $${opp.sellPrice} (+${opp.profitPercent}%)`);
    });
  });

  // Portfolio valuations every 60s
  client.subscribe('/topic/portfolio', msg => { /* ... */ });

  // Price alert triggers
  client.subscribe('/topic/alerts', msg => { /* ... */ });
};

client.activate();
```

---

## Arbitrage Algorithm

```
For each coin C:
  prices ← simulateExchangePrices(C, referencePrice)
  
  For each pair (buyVenue, sellVenue) where buyVenue ≠ sellVenue:
    buyPrice  ← buyVenue.ask
    sellPrice ← sellVenue.bid
    grossSpread ← sellPrice - buyPrice
    
    if grossSpread ≤ 0: skip
    
    fees ← buyPrice × buyTakerFee + sellPrice × sellTakerFee
    netProfit ← grossSpread - fees
    netProfitPct ← (netProfit / buyPrice) × 100
    
    if netProfitPct ≥ MIN_THRESHOLD (0.15%):
      emit ArbitrageOpportunity(severity, estimatedWindow, estimatedProfit10k)

Sort opportunities by netProfitPct descending
```

---

## Project Structure

```
src/
├── main/java/com/cryptobot/
│   ├── CryptoArbitrageApplication.java      # Entry point
│   ├── config/
│   │   ├── AppConfig.java                   # Beans: cache, ObjectMapper
│   │   └── WebSocketConfig.java             # STOMP broker config
│   ├── controller/
│   │   └── MarketController.java            # All REST endpoints
│   ├── model/
│   │   ├── CryptoPrice.java                 # Price snapshot
│   │   ├── PortfolioHolding.java            # Portfolio position
│   │   ├── ArbitrageOpportunity.java        # Detected opportunity
│   │   ├── ExchangePrice.java               # Per-exchange price
│   │   └── PriceAlert.java                  # User price alert
│   ├── service/
│   │   ├── CoinGeckoApiClient.java          # CoinGecko REST wrapper
│   │   ├── ExchangeSimulatorService.java    # Gaussian price variance
│   │   ├── ArbitrageDetectionEngine.java    # Core algorithm
│   │   ├── PortfolioService.java            # Holdings + valuation
│   │   ├── AlertManagerService.java         # Alert CRUD + history
│   │   └── MarketDataScheduler.java         # Scheduled orchestration
│   └── websocket/
│       └── LiveUpdateBroadcaster.java       # STOMP push broadcaster
└── test/java/com/cryptobot/
    └── ArbitrageDetectionEngineTest.java    # JUnit 5 unit tests
```

---

## Testing

```bash
mvn test
```

Tests cover:
- Profitable opportunity detection with real spread/fee arithmetic
- Sub-threshold filtering
- Equal-price no-opportunity case
- Severity classification at all boundary values
- Result ordering by profit percentage
- Single-exchange no-op case

---

## Configuration

All tuneable via `application.properties`:

| Property                          | Default | Description                   |
|-----------------------------------|---------|-------------------------------|
| `server.port`                     | 8080    | HTTP server port              |
| `spring.task.scheduling.pool.size`| 4       | Scheduler thread pool         |

Arbitrage thresholds are compile-time constants in `ArbitrageDetectionEngine`:
- `MIN_PROFIT_THRESHOLD` — `0.15%` (filters noise)
- `NOTIONAL_TRADE_USD`   — `$10,000` (for estimated profit calculation)

---

## License

MIT — see [LICENSE](LICENSE).

---

*Built with Spring Boot 3.2 · CoinGecko API · Apache Commons Math*
