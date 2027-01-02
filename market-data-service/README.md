# Market Data Service

The **Market Data Service** (`market-data-service`) is an event-driven microservice in the Crypto Exchange platform responsible for real-time ingestion, normalization, and distribution of external market data.

## Table of Contents

- [Architectural Overview & Hexagonal Ports & Adapters](#architectural-overview--hexagonal-ports--adapters)
  - [Pluggable Provider Support](#pluggable-provider-support)
- [Core Operational Strategies](#core-operational-strategies)
  - [1. Combined Stream Multiplexing](#1-combined-stream-multiplexing)
  - [2. Proactive 23h50m Rollover & Candidate Timeout Watchdog](#2-proactive-23h50m-rollover--candidate-timeout-watchdog)
  - [3. Exponential Backoff with Full Jitter](#3-exponential-backoff-with-full-jitter)
  - [4. Heartbeats & Liveness Watchdog](#4-heartbeats--liveness-watchdog)
  - [5. Bounded Frame Buffer & OOM DoS Defense (2MB)](#5-bounded-frame-buffer--oom-dos-defense-2mb)
  - [6. Financial Invariants & Data Integrity Validation](#6-financial-invariants--data-integrity-validation)
  - [7. Native Java 21 & Virtual Threads](#7-native-java-21--virtual-threads)
- [Redis Write-Through Cache & Distributed Monotonic Guard](#redis-write-through-cache--distributed-monotonic-guard)
  - [Cache Key Layout](#cache-key-layout)
  - [No-TTL Strategy](#no-ttl-strategy)
  - [Atomic Redis Lua Monotonic Sequence Guard](#atomic-redis-lua-monotonic-sequence-guard)
  - [Cold Start Handling (HTTP 503 vs HTTP 404)](#cold-start-handling-http-503-vs-http-404)
- [TimescaleDB Time-Series Storage & Continuous Aggregates](#timescaledb-time-series-storage--continuous-aggregates)
- [Canonical Domain Models](#canonical-domain-models)
- [Configuration Reference](#configuration-reference)
  - [Environment Variables](#environment-variables)
- [Package Structure](#package-structure)
- [Testing & Quality Assurance](#testing--quality-assurance)
  - [Testing Strategy](#testing-strategy)
  - [Running Verification Tasks](#running-verification-tasks)
- [Local Development & Testing Guide](#local-development--testing-guide)
- [References](#references)

---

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
        RedisCache["Redis Snapshot Cache\n(Atomic Lua Guard)"]
        Timescale["TimescaleDB OHLCV\n(Hypertables & Continuous Aggregates)"]
        KafkaBus["Kafka Reference Events"]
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

### 2. Proactive 23h50m Rollover & Candidate Timeout Watchdog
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
    Note over M: Start 30s Candidate Watchdog Timer
    B->>SC: 4. Inbound Stream Frame (Candidate)
    M->>M: 5. isValidFrame() verification probe
    Note over M: Candidate verified! Cancel 30s Timer & CAS Swap
    M->>AC: 6. close(1000, "Rollover")
    AC-->>B: 7. Graceful TCP Close
    Note over M: Candidate promoted to ActiveSocket
    B->>SC: 8. Continuous Stream Frames
    SC->>M: 9. parseAndDispatch() to MarketDataStreamListener
```

- **Candidate Verification**: The candidate connection verifies data flow by receiving and validating a full frame (`isValidFrame`) without dispatching duplicate data downstream while the old connection is still streaming.
- **Candidate Timeout Watchdog (30s)**: If the candidate connection is established but stalls without receiving a valid probe frame within 30 seconds (zombie socket), `handleCandidateTimeout()` aborts the candidate socket and reschedules rollover retry in 1 minute.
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

### 5. Bounded Frame Buffer & OOM DoS Defense (2MB)
To prevent Out-Of-Memory (OOM) heap exhaustion attacks from fragmented or malformed WebSocket streams:
- `BinanceStreamSession` enforces a strict ceiling of **`MAX_FRAME_SIZE = 2MB`** on the internal frame assembly buffer (`textBuffer`).
- If accumulated fragmented text exceeds 2MB, the buffer is purged immediately, a warning log is recorded, and the socket is aborted (`webSocket.abort()`), protecting JVM stability.

### 6. Financial Invariants & Data Integrity Validation
External exchange data is treated as untrusted input. Before mapping to domain records or propagating downstream, `BinanceStreamParser` validates financial invariants:
- **Price & Quantity Positivity**: `price > 0`, `quantity > 0` for all trade, candle, and depth price levels.
- **OHLC Consistency**: High price must be $\ge$ low price; open/close prices must be positive.
- **Timestamp Sanity**: Event timestamps must not be in the future ($> \text{now} + 5\text{ minutes}$).
- **Non-Fatal Dropping**: Violations drop the single invalid frame, increment `marketdata.binance.parse.errors`, and log warnings without breaking WebSocket connectivity or interrupting other pairs.

### 7. Native Java 21 & Virtual Threads
- Built entirely on Java 21's native `java.net.http.HttpClient` and `java.net.http.WebSocket.Listener`.
- Requires zero external WebSocket dependencies (e.g. Netty, Tyrus, or OkHttp) in production.
- Powered by Java 21 Virtual Threads (`spring.threads.virtual.enabled: true`), scheduling non-blocking tasks on carrier threads with minimal memory overhead.

---

## Redis Write-Through Cache & Distributed Monotonic Guard

`RedisMarketDataCacheService` maintains real-time snapshots in Redis using a **Write-Through** pattern directly fed by WebSocket events.

### Cache Key Layout

| Redis Key | Content | Format | TTL |
| :--- | :--- | :--- | :--- |
| `ticker:{symbol}` | 24-hour rolling ticker snapshot | JSON (`RedisTickerCacheDto`) | None (`-1`) |
| `candle:{symbol}:1m:live` | Currently forming 1-minute candle (`k.x == false`) | JSON (`RedisCandleCacheDto`) | None (`-1`) |
| `depth:{symbol}` | Level-2 order book depth snapshot (top 20 bids/asks) | JSON (`RedisOrderBookCacheDto`) | None (`-1`) |
| `depth:{symbol}:seq` | Monotonic sequence tracker (`lastUpdateId`) | Long integer string | None (`-1`) |

### No-TTL Strategy
Keys have **no expiration (`TTL = -1`)**:
1. **Low Liquidity Safety**: In low-volume trading pairs, intervals between trades can exceed typical TTLs; no-TTL prevents empty chart / UI glitches.
2. **Continuous Overwriting**: High-throughput WebSocket ticks continuously overwrite keys in place (`SET key value`).
3. **Fail-Open Resilience**: If Redis goes down, WebSocket streaming continues uninterrupted while failures increment `marketdata.redis.errors`.

### Atomic Redis Lua Monotonic Sequence Guard
To prevent out-of-order packet delivery from causing depth snapshots to "travel backward in time" across distributed multi-pod instances:
```lua
local current_seq = redis.call('GET', KEYS[2])
if not current_seq or tonumber(ARGV[2]) > tonumber(current_seq) then
    redis.call('SET', KEYS[1], ARGV[1])
    redis.call('SET', KEYS[2], ARGV[2])
    return 1
else
    return 0
end
```
- **Atomicity**: Executed atomically on Redis; older snapshots (`new_update_id <= current_seq`) are rejected (`return 0`), ensuring distributed monotonic ordering across multi-pod replicas without state desynchronization.
- **Fail-Open Resilience**: If Redis connectivity fails, the error is logged and incremented on Micrometer metric `marketdata.redis.errors` without crashing the ingest pipeline.

### Cold Start Handling (HTTP 503 vs HTTP 404)
To avoid Cache Stampede to the database during service startup:
- Query APIs never query TimescaleDB for live ticker prices.
- If a trading pair is not configured in `marketdata.binance.symbols`: returns **HTTP 404** (`TRADING_PAIR_NOT_FOUND`).
- If a pair is supported but the initial snapshot has not arrived yet during cold start: returns **HTTP 503** (`SERVICE_UNAVAILABLE`, message: `Market data ticker is initializing for symbol 'BTC_USDT'`) to clearly signal that data is warming up.

---

## TimescaleDB Time-Series Storage & Continuous Aggregates

Historical trade persistence and candlestick rollups are managed via TimescaleDB (PostgreSQL engine) under Flyway migration `V1__init.sql`:

```sql
-- 1-day chunk hypertable for high-throughput trade execution ticks
CREATE TABLE trades (
    executed_at TIMESTAMPTZ NOT NULL,
    trade_id UUID NOT NULL,
    trade_sequence BIGINT NOT NULL,
    symbol VARCHAR(20) NOT NULL,
    price NUMERIC(24,8) NOT NULL,
    quantity NUMERIC(32,8) NOT NULL,
    quote_quantity NUMERIC(32,8) NOT NULL,
    maker_side VARCHAR(10) NOT NULL,
    PRIMARY KEY (executed_at, trade_id, symbol)
);
SELECT create_hypertable('trades', by_range('executed_at', INTERVAL '1 day'));

-- Base 1-minute OHLCV continuous aggregate view
CREATE MATERIALIZED VIEW candles_1m
WITH (timescaledb.continuous) AS
SELECT
    time_bucket('1 minute', executed_at) AS bucket,
    symbol,
    FIRST(price, executed_at) AS open,
    MAX(price) AS high,
    MIN(price) AS low,
    LAST(price, executed_at) AS close,
    SUM(quantity) AS volume,
    SUM(quote_quantity) AS quote_volume,
    COUNT(*) AS trade_count
FROM trades
GROUP BY bucket, symbol
WITH NO DATA;
```

---

## Canonical Domain Models

All domain events are immutable records in package `com.cryptoexchange.marketdata.domain.reference`:

| Domain Record | Description | Key Fields | Wire Precision |
| :--- | :--- | :--- | :--- |
| `ReferenceTrade` | Individual executed trade tick | `tradeId`, `symbol`, `price`, `quantity`, `tradeTime`, `takerSide` | `BigDecimal`, `Instant` |
| `ReferenceCandle` | OHLCV aggregation candlestick | `symbol`, `interval`, `openTime`, `closeTime`, `open`, `high`, `low`, `close`, `volume`, `isClosed` | `BigDecimal`, `Instant` |
| `ReferenceTicker` | 24-hour rolling ticker statistics | `symbol`, `lastPrice`, `priceChange`, `priceChangePercent`, `highPrice`, `lowPrice`, `volume`, `quoteVolume`, `bestBid`, `bestAsk`, `eventTime` | `BigDecimal`, `Instant` |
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
      - kline_5m
      - kline_15m
      - kline_1h
      - kline_4h
      - kline_1d
      - ticker
      - depth20@100ms
    rollover-interval: 1430m # 23h50m
    watchdog-timeout: 3m
    reconnect:
      initial-backoff: 1s
      multiplier: 2.0
      max-backoff: 30s
      healthy-threshold: 60s
```

Candle and depth updates are published to `marketdata.ticks` by a dedicated worker. When its queue fills, the producer drops incoming updates and increments `marketdata.kafka.ticks.dropped`. The Redis cache continues receiving live updates.

### Environment Variables

| Variable | Description | Default |
| :--- | :--- | :--- |
| `PORT` | Server HTTP port | `8084` |
| `BINANCE_WS_URL` | Base WebSocket endpoint for Binance stream | `wss://stream.binance.com:9443` |
| `MARKETDATA_PROVIDER` | Active ingestion provider adapter | `binance` |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | Kafka brokers for public candle and depth updates | `localhost:9092` |
| `SPRING_DATA_REDIS_HOST` | Hostname for Redis cache | `localhost` |
| `SPRING_DATA_REDIS_PORT` | Port for Redis cache | `6379` |
| `POSTGRES_HOST` | Hostname for TimescaleDB | `localhost` |
| `POSTGRES_PORT` | Port for TimescaleDB | `5432` |
| `API_DOCS_ENABLED` | Enable public External OpenAPI spec at `/v3/api-docs/external` (disabled fail-closed by default) | `false` |

---

## Package Structure

```
market-data-service/src/main/java/com/cryptoexchange/marketdata/
├── MarketDataServiceApplication.java      # Spring Boot main entrypoint
├── cache/                                 # Write-through Redis cache layer
│   ├── RedisMarketDataCacheService.java   # Snapshot cache & atomic Lua sequence guard
│   └── dto/                               # High-throughput wire cache DTOs
│       ├── RedisCandleCacheDto.java
│       ├── RedisOrderBookCacheDto.java
│       └── RedisTickerCacheDto.java
├── client/binance/                        # Inbound Binance ingestion adapter
│   ├── BinanceWebSocketClient.java        # WebSocket lifecycle, rollover & watchdog
│   ├── BinanceStreamSession.java          # WebSocket framing, ping/pong & buffer ceiling
│   ├── config/
│   │   └── BinanceProperties.java         # ConfigurationProperties & symbol normalization
│   ├── dto/                               # Binance wire JSON DTOs
│   │   ├── BinanceRawTrade.java
│   │   ├── BinanceRawKline.java
│   │   ├── BinanceRawTicker.java
│   │   └── BinanceRawDepth.java
│   ├── parser/
│   │   └── BinanceStreamParser.java       # Stream demuxer, symbol resolver & financial validator
│   └── reconnect/
│       └── BackoffStrategy.java           # Exponential backoff with full jitter
├── controller/
│   └── TickerController.java              # Public ticker REST endpoints
├── domain/reference/                      # Canonical immutable reference models
│   ├── PriceLevel.java
│   ├── ReferenceCandle.java
│   ├── ReferenceOrderBook.java
│   ├── ReferenceTicker.java
│   └── ReferenceTrade.java
├── exception/
│   ├── GlobalExceptionHandler.java    # RFC 7807 problem details handler
│   └── ServiceUnavailableException.java   # Cold start 503 exception
├── port/
│   ├── CompositeMarketDataStreamListener.java # Fan-out multi-listener dispatcher
│   ├── LoggingMarketDataStreamListener.java   # Fallback logger listener
│   └── MarketDataStreamListener.java          # Ingestion output port interface
└── service/
    └── TickerQueryService.java            # Ticker query application service
```

---

## Testing & Quality Assurance

The module strictly enforces all repository quality gates (Spotless, Checkstyle, SpotBugs, JaCoCo test coverage).

### Testing Strategy
- **Unit Tests** (`src/test/java/` ending in `Test`):
  - `BinanceWebSocketClientTest`: Lifecycle, Candidate 30s timeout watchdog, pong replies, silence watchdog abort, rollover cutover.
  - `BinanceStreamSessionTest`: Fragmented frame assembly, 2MB buffer overflow abort, immediate pong replies.
  - `BinanceStreamParserTest`: Jackson deserialization, financial invariant validation (negative prices, future timestamps, invalid depth sequences).
  - `RedisMarketDataCacheServiceTest`: Atomic Lua script execution, fail-open resilience, deep immutability.
  - `TickerQueryServiceTest`: Supported vs unsupported symbols, cold start HTTP 503 handling, multiGet batching.
  - `TickerControllerTest`: REST API envelope mapping, HTTP 404, HTTP 400, and HTTP 503 validation.
- **Integration Tests** (`src/integrationTest/java/` ending in `IT`):
  - `BinanceWebSocketClientIT`: OkHttp `MockWebServer` simulating WebSocket handshake, stream multiplexing, ping/pong frames, proactive rollover, and invalid frame dropping.
  - `RedisMarketDataCacheIT`: Testcontainers / local Redis verifying real write-through cache updates, no-TTL guarantees, and atomic monotonic sequence guards.
  - `TickerEndpointIT`: End-to-end REST endpoint integration tests.

### Running Verification Tasks

```bash
# Run unit tests
./gradlew :market-data-service:test

# Run integration tests (MockWebServer & Redis)
./gradlew :market-data-service:integrationTest

# Enforce code style with Spotless
./gradlew :market-data-service:spotlessCheck

# Apply Spotless formatting
./gradlew :market-data-service:spotlessApply

# Enforce Checkstyle & SpotBugs rules
./gradlew :market-data-service:checkstyleMain :market-data-service:spotbugsMain

# Run JaCoCo code coverage verification
./gradlew :market-data-service:jacocoTestReport :market-data-service:jacocoTestCoverageVerification

# Full quality gate verification
./gradlew :market-data-service:check
```

---

## Local Development & Testing Guide

### 1. Start Infrastructure Dependencies
Start TimescaleDB and Redis using Docker Compose from the project root:
```bash
docker compose up -d timescaledb redis
```

### 2. Run Market Data Service
```bash
# Set API_DOCS_ENABLED=true locally to expose /v3/api-docs/external for API Gateway Scalar UI
API_DOCS_ENABLED=true ./gradlew :market-data-service:bootRun
```
Upon startup, the service connects to Binance Public Combined Streams (`wss://stream.binance.com:9443`) and begins caching tickers, klines, and depth snapshots in Redis.

### 3. Verify Endpoints Locally
```bash
# Query single trading pair ticker
curl -s http://localhost:8084/ticker/BTC_USDT | jq .

# Query all configured trading pair tickers
curl -s http://localhost:8084/ticker | jq .

# Fetch public External OpenAPI spec (requires API_DOCS_ENABLED=true)
curl -s http://localhost:8084/v3/api-docs/external | jq '.paths | keys'

# Check Prometheus metrics
curl -s http://localhost:8084/actuator/prometheus | grep marketdata
```

---

## References

- [Crypto Exchange Root README](../README.md)
- [ADR 0008: Binance WebSocket Client & Rollover Strategy](../docs/adr/0008-binance-websocket-client-and-rollover-strategy.md)
- [Comprehensive Market Data Guide (Vietnamese)](../MARKET-DATA-EXPLAINED.md)
