# Market Data Service

The **Market Data Service** (`market-data-service`) is an event-driven microservice in the Crypto Exchange platform responsible for real-time ingestion, normalization, and distribution of external market data.

## Table of Contents

- [Architectural Overview & Hexagonal Ports & Adapters](#architectural-overview--hexagonal-ports--adapters)
  - [Pluggable Provider Support](#pluggable-provider-support)
- [Core Operational Strategies](#core-operational-strategies)
  - [1. Combined Stream Multiplexing](#1-combined-stream-multiplexing)
  - [2. Proactive 23h50m Connection Rollover](#2-proactive-23h50m-connection-rollover)
  - [3. Exponential Backoff with Full Jitter](#3-exponential-backoff-with-full-jitter)
  - [4. Heartbeats & Liveness Watchdog](#4-heartbeats--liveness-watchdog)
  - [5. Native Java 21 & Virtual Threads](#5-native-java-21--virtual-threads)
- [Canonical Domain Models](#canonical-domain-models)
- [Configuration Reference](#configuration-reference)
  - [Environment Variables](#environment-variables)
- [Package Structure](#package-structure)
- [Testing & Quality Assurance](#testing--quality-assurance)
  - [Testing Strategy](#testing-strategy)
  - [Running Verification Tasks](#running-verification-tasks)
- [References](#references)

Operating on port `8084`, it connects to public cryptocurrency exchange streams (Binance WebSocket Combined Stream), normalizes raw provider payloads into canonical domain events via an Anti-Corruption Layer (ACL), and serves as the trusted reference price source for platform-wide trading operations:
- **Reference Price Index**: Displaying real-time benchmark prices on the user interface.
- **Circuit Breakers**: Enforcing pre-trade order price protection limits ($\pm 10\%$) against predatory pricing or flash spikes.
- **Liquidity Seeder Bot**: Guiding spread calculation and order book seeding.
- **Historical OHLCV**: Ingesting high-resolution candlestick data into TimescaleDB and caching real-time order books/tickers in Redis.

---

## Architectural Overview & Hexagonal Ports & Adapters

The service implements Hexagonal Architecture (Ports and Adapters). External wire schemas and provider-specific quirks are completely isolated from internal exchange business logic by an Anti-Corruption Layer (ACL).

```mermaid
flowchart TD
    subgraph External ["External Market Data Providers"]
        BinanceWS["Binance Combined Stream\n(wss://stream.binance.com:9443)"]
        OtherProvider["Other Exchanges\n(Coinbase / OKX / Bybit)"]
    end

    subgraph MDS ["market-data-service (:8084)"]
        subgraph Adapter ["Inbound Ingestion Adapter"]
            Client["BinanceWebSocketClient\n(Java 21 Virtual Threads)"]
            Parser["BinanceStreamParser\n(JSON Deserializer & Validator)"]
        end

        subgraph Port ["Outbound Ingestion Port"]
            ListenerPort["MarketDataStreamListener\n(Core Contract)"]
        end

        subgraph Domain ["Internal Reference Domain Models"]
            Trade["ReferenceTrade"]
            Candle["ReferenceCandle"]
            Ticker["ReferenceTicker"]
            Book["ReferenceOrderBook / PriceLevel"]
        end
    end

    subgraph Downstream ["Platform Consumers"]
        RedisCache["Redis Snapshot Cache\n(#39)"]
        Timescale["TimescaleDB OHLCV\n(#38)"]
        KafkaBus["Kafka Reference Events\n(#37)"]
        CircuitBreaker["Trading Price Band Protection\n(±10%)"]
    end

    BinanceWS -->|Raw Combined JSON| Client
    Client --> Parser
    Parser --> Domain
    Domain --> ListenerPort
    ListenerPort --> RedisCache
    ListenerPort --> Timescale
    ListenerPort --> KafkaBus
    KafkaBus --> CircuitBreaker
```

### Pluggable Provider Support
The Binance adapter is conditionally loaded via Spring Boot auto-configuration:
```yaml
marketdata:
  provider: binance
```
Adding or substituting an exchange provider (e.g. Coinbase or OKX) is purely additive: implement a new adapter component conforming to `MarketDataStreamListener` and activate it via the `marketdata.provider` property. Downstream storage, caches, and trading services require zero modifications.

---

## Core Operational Strategies

### 1. Combined Stream Multiplexing
Connecting to individual streams per symbol risks violating Binance IP rate limits (300 connections per 5 minutes). Market Data Service multiplexes all configured pairs and stream types across a single combined WebSocket connection:
- **Canonical Symbol**: Configured in domain format (`BTC_USDT`, `ETH_USDT`).
- **Wire Symbol Normalization**: Strips underscores and converts to lowercase (`btcusdt`, `ethusdt`).
- **Stream Path**: `wss://stream.binance.com:9443/stream?streams=btcusdt@trade/btcusdt@kline_1m/btcusdt@ticker/btcusdt@depth20@100ms/...`
- **Dynamic Depth Symbol Injection**: While `trade`, `kline`, and `ticker` payloads contain the symbol (`s`), Binance `depth20` payloads omit the symbol from the inner `data` JSON. The `BinanceStreamParser` automatically extracts the wire symbol from the outer `"stream"` property (`btcusdt@depth20@100ms`) and injects the resolved canonical `Symbol` into `ReferenceOrderBook`.

### 2. Proactive 23h50m Connection Rollover
Binance servers forcibly terminate any WebSocket connection older than 24 hours. Waiting for this disconnect causes a 1–3 second outage during TCP/TLS renegotiation.

Market Data Service implements a proactive connection rollover at **23 hours 50 minutes** (10 minutes before the hard limit):

```mermaid
sequenceDiagram
    autonumber
    participant B as Binance Server
    participant AC as Active WebSocket
    participant SC as Rollover Candidate
    participant M as BinanceWebSocketClient

    Note over M,B: Active Connection Healthy at 23h50m
    M->>B: 1. Initiate parallel connection (SC)
    B-->>SC: 2. WebSocket Handshake Completed
    SC-->>M: 3. onOpen() -> Registered as Candidate
    B->>SC: 4. Inbound Stream Frame (Candidate)
    M->>M: 5. isValidFrame() verification probe
    Note over M: Candidate verified! Atomic CAS Pointer Swap
    M->>AC: 6. close(1000, "Rollover")
    AC-->>B: 7. Graceful TCP Close
    Note over M: Candidate promoted to ActiveSocket
    B->>SC: 8. Continuous Stream Frames
    SC->>M: 9. parseAndDispatch() to MarketDataStreamListener
```

- **Candidate Verification**: The candidate connection verifies data flow by receiving and validating a full frame (`isValidFrame`) without dispatching duplicate data downstream while the old connection is still streaming.
- **Atomic Pointer Swap**: `activeSocket.getAndSet(candidateSocket)` swaps active sockets atomically in a thread-safe operation.
- **Zero Data Gap & No Duplicates**: The old connection is closed gracefully (`1000 "Rollover"`) only after the new connection is actively receiving market data.

### 3. Exponential Backoff with Full Jitter
To prevent IP bans (HTTP 429 and HTTP 418) caused by reconnection storms during network partitions or exchange maintenance:
- **Formula**:
  $$\text{backoff} = \min(30\text{s}, 1\text{s} \times 2^{\text{attempt}})$$
  $$\text{sleep} = \text{random}(0, \text{backoff})$$
- **Full Jitter**: Distributes reconnections uniformly across the backoff window to avoid lockstep retry collisions.
- **Healthy Reset**: Once a connection remains stable for $\ge 60$ seconds, the attempt counter resets to 0.

### 4. Heartbeats & Liveness Watchdog
- **Unsolicited Pings**: Immediately responds with a WebSocket Pong frame upon receiving Ping frames from Binance.
- **Half-Open Socket Watchdog**: Network partitions or NAT drops can freeze sockets without triggering TCP FIN/RST. A background watchdog executes every 30 seconds: if no message has arrived across active pairs for $> 3$ minutes, the socket is declared half-open, aborted via `webSocket.abort()`, and reconnects with exponential backoff.

### 5. Native Java 21 & Virtual Threads
- Built entirely on Java 21's native `java.net.http.HttpClient` and `java.net.http.WebSocket.Listener`.
- Requires zero external WebSocket dependencies (e.g. Netty, Tyrus, or OkHttp) in production.
- Powered by Java 21 Virtual Threads (`spring.threads.virtual.enabled: true`), scheduling non-blocking tasks on carrier threads with minimal memory overhead.

---

## Canonical Domain Models

All domain events are immutable records in package `com.cryptoexchange.marketdata.domain.reference`:

| Domain Record | Description | Key Fields | Wire Precision |
| :--- | :--- | :--- | :--- |
| `ReferenceTrade` | Individual executed trade tick | `tradeId`, `symbol`, `price`, `quantity`, `tradeTime`, `buyerIsMaker` | `BigDecimal`, `Instant` |
| `ReferenceCandle` | OHLCV aggregation candlestick | `symbol`, `interval`, `openTime`, `closeTime`, `open`, `high`, `low`, `close`, `volume`, `quoteVolume`, `tradeCount`, `closed` | `BigDecimal`, `Instant` |
| `ReferenceTicker` | 24-hour rolling ticker statistics | `symbol`, `lastPrice`, `priceChange`, `priceChangePercent`, `highPrice`, `lowPrice`, `volume`, `quoteVolume`, `eventTime` | `BigDecimal`, `Instant` |
| `ReferenceOrderBook` | Top 20 depth snapshot with bids/asks | `symbol`, `lastUpdateId`, `bids`, `asks`, `eventTime` | `List<PriceLevel>` (`BigDecimal`) |

---

## Configuration Reference

Settings are configured in `application.yml` under `marketdata`:

```yaml
spring:
  threads:
    virtual:
      enabled: true
server:
  port: 8084

marketdata:
  provider: binance
  binance:
    ws-base-url: ${BINANCE_WS_URL:wss://stream.binance.com:9443}
    symbols:
      - BTC_USDT
      - ETH_USDT
    streams:
      - trade
      - kline_1m
      - ticker
      - depth20@100ms
    rollover-interval: 23h50m
    watchdog-timeout: 3m
    reconnect:
      initial-backoff: 1s
      multiplier: 2.0
      max-backoff: 30s
      healthy-threshold: 60s
```

### Environment Variables

| Variable | Description | Default |
| :--- | :--- | :--- |
| `PORT` | Server HTTP port | `8084` |
| `BINANCE_WS_URL` | Base WebSocket endpoint for Binance stream | `wss://stream.binance.com:9443` |
| `MARKETDATA_PROVIDER` | Active ingestion provider adapter | `binance` |

---

## Package Structure

```
market-data-service/src/main/java/com/cryptoexchange/marketdata/
├── MarketDataServiceApplication.java      # Spring Boot main entrypoint
├── client/binance/
│   ├── BinanceWebSocketClient.java        # WebSocket lifecycle, rollover & watchdog
│   ├── BinanceStreamSession.java          # WebSocket framing, ping/pong & rollover probe
│   ├── config/
│   │   └── BinanceProperties.java         # Bound ConfigurationProperties & symbol validation
│   ├── dto/                               # Binance raw wire JSON DTOs
│   │   ├── BinanceRawTrade.java
│   │   ├── BinanceRawKline.java
│   │   ├── BinanceRawTicker.java
│   │   └── BinanceRawDepth.java
│   ├── parser/
│   │   └── BinanceStreamParser.java       # Stream demuxer, symbol resolver & ACL mapper
│   └── reconnect/
│       └── BackoffStrategy.java           # Exponential backoff with full jitter
├── domain/reference/                      # Canonical immutable reference models
│   ├── PriceLevel.java
│   ├── ReferenceCandle.java
│   ├── ReferenceOrderBook.java
│   ├── ReferenceTicker.java
│   └── ReferenceTrade.java
└── port/
    ├── MarketDataStreamListener.java      # Ingestion output port interface
    └── LoggingMarketDataStreamListener.java # Fallback console logger (@ConditionalOnMissingBean)
```

---

## Testing & Quality Assurance

The module strictly enforces all repository quality gates (Spotless, Checkstyle, SpotBugs, JaCoCo $\ge 80\%$ test coverage).

### Testing Strategy
- **Unit Tests** (`src/test/java/` ending in `Test`):
  - `BinanceWebSocketClientTest`: Mockito-based lifecycle, pong response on ping, candidate socket isolation, silence watchdog abortion, cutover atomic swap.
  - `BinanceStreamParserTest`: Jackson deserialization for all streams, stream symbol injection, unmapped symbol handling, malformed payload error metric counter.
  - `BinancePropertiesTest`: Symbol normalization (`toWireSymbol`), canonical symbol format validation (`BASE_QUOTE` fail-fast), query string construction.
  - `BackoffStrategyTest`: Exponential calculation, full jitter bounds, 60s healthy threshold reset.
- **Integration Tests** (`src/integrationTest/java/` ending in `IT`):
  - `BinanceWebSocketClientIT`: Deterministic end-to-end integration tests using OkHttp `MockWebServer`.
  - Validates real WebSocket handshake, trade/ticker/kline/depth stream ingestion, MockWebServer unsolicited Ping/Pong verification, disconnect reconnection, and zero-gap 23h50m proactive rollover.

### Running Verification Tasks

```bash
# Run unit tests
./gradlew :market-data-service:test

# Run integration tests (MockWebServer)
./gradlew :market-data-service:integrationTest

# Enforce code style with Spotless
./gradlew :market-data-service:spotlessCheck

# Enforce Checkstyle & SpotBugs rules
./gradlew :market-data-service:checkstyleMain :market-data-service:spotbugsMain

# Run JaCoCo code coverage verification (>= 80%)
./gradlew :market-data-service:jacocoTestCoverageVerification

# Full quality gate verification
./gradlew :market-data-service:check
```

---

## References

- [Crypto Exchange Root README](../README.md)
