# Common Module

The **Common Module** (`common`) provides the canonical domain contracts, event schemas, command models, REST envelopes, and financial utility primitives shared across all microservices in the Crypto Exchange platform (`trading-service`, `wallet-service`, `auth-service`, `market-data-service`, and `api-gateway`).

## Table of Contents

- [Architectural Overview](#architectural-overview)
- [Canonical Domain Models & Precision](#canonical-domain-models--precision)
  - [Asset & Symbol Value Objects](#asset--symbol-value-objects)
  - [Fixed-Point Arithmetic (FixedPoint)](#fixed-point-arithmetic-fixedpoint)
- [Kafka Domain Events (DomainEvent)](#kafka-domain-events-domainevent)
  - [Sealed Event Hierarchy](#sealed-event-hierarchy)
  - [Order Termination Events (OrderTerminationEvent)](#order-termination-events-orderterminationevent)
  - [Kafka Topic Catalog](#kafka-topic-catalog)
- [Matching Engine Commands (OrderCommand)](#matching-engine-commands-ordercommand)
- [REST API Envelopes & Error Handling](#rest-api-envelopes--error-handling)
  - [Success Response (ApiResponse)](#success-response-apiresponse)
  - [Problem Details (ApiErrorResponse)](#problem-details-apierrorresponse)
  - [Error Code Catalog (ErrorCode)](#error-code-catalog-errorcode)
- [Inter-Service DTOs](#inter-service-dtos)
- [Usage & Verification Guide](#usage--verification-guide)
  - [Adding Dependency](#adding-dependency)
  - [Verification Commands](#verification-commands)

---

## Architectural Overview

In a distributed, event-driven trading platform, shared contracts must guarantee absolute data integrity, deterministic serialization, and zero-lookup event processing. The `common` module acts as the single source of truth for:

- **Type-safe Event Streaming**: Polymorphic JSON serialization for Kafka events with Java 21 sealed hierarchies enabling compile-time exhaustiveness checking.
- **Financial Invariant Enforcement**: Fail-fast validation in compact constructors preventing corrupted records from entering matching or wallet pipelines.
- **Standardized API Contracts**: Uniform envelopes for REST responses and RFC 7807 problem details across all microservice boundaries.

```mermaid
flowchart TD
    subgraph Core ["common Module"]
        Domain["Value Objects\nAsset, Symbol, FixedPoint"]
        Events["Domain Events\nDomainEvent, OrderTerminationEvent"]
        Commands["Order Commands\nPlaceOrderCommand, CancelOrderCommand"]
        Envelopes["REST Envelopes\nApiResponse, ApiErrorResponse, ErrorCode"]
    end

    API["api-gateway"] -.-> Envelopes
    Auth["auth-service"] -.-> Envelopes
    Trading["trading-service"] --> Events
    Trading --> Commands
    Trading --> Domain
    Wallet["wallet-service"] --> Events
    Wallet --> Domain
    Market["market-data-service"] --> Events
    Market --> Domain
```

---

## Canonical Domain Models & Precision

### Asset & Symbol Value Objects

- **`Asset`**: Value object encapsulating cryptocurrency and fiat currency codes (e.g. `BTC`, `USDT`, `ETH`).
  - Validates 2–10 uppercase alphanumeric characters (`^[A-Z0-9]{2,10}$`).
  - Serializes and deserializes directly as a plain JSON string literal via `@JsonValue` and `@JsonCreator`.
- **`Symbol`**: Value object representing a trading pair (e.g. `BTC_USDT`).
  - Enforces canonical internal representation using underscores (`BASE_QUOTE`).
  - Forbids identical base and quote assets.
  - Exposes helper methods: `base()`, `quote()`, and `displayFormat()` (e.g. `BTC/USDT`).

### Fixed-Point Arithmetic (FixedPoint)

To prevent floating-point precision loss and eliminate garbage collection pressure during matching, internal financial calculations scale values by $10^8$ (8 decimal places / Satoshi scale):

$$\text{FixedPoint Value} = \text{Decimal Value} \times 10^8$$

The `FixedPoint` utility provides:
- **`fromBigDecimal(BigDecimal)`** & **`toBigDecimal(long)`**: Boundary conversions with overflow and precision checks.
- **`multiply(long price, long quantity)`**: Zero-GC quote notional calculation $(\text{price} \times \text{quantity}) / 10^8$ using 128-bit intermediate arithmetic via `Math.multiplyHigh`.
- **`divide(long quoteAmount, long price)`**: Zero-GC base quantity calculation $(\text{quoteAmount} \times 10^8) / \text{price}$ with exact astronomical fallback.

---

## Kafka Domain Events (DomainEvent)

All core platform events implement the Java 21 `sealed interface DomainEvent`. Jackson handles polymorphic serialization via the discriminator property `"eventType"`.

### Sealed Event Hierarchy

```mermaid
classDiagram
    class DomainEvent {
        <<interface>>
        +UUID eventId()
        +Instant timestamp()
        +String traceId()
    }
    class OrderAcceptedEvent
    class OrderTriggeredEvent
    class TradeExecutedEvent
    class TickerUpdateEvent
    class CandleUpdateEvent
    class OrderTerminationEvent {
        <<interface>>
        +UUID orderId()
        +UUID userId()
        +Symbol symbol()
        +OrderSide side()
        +BigDecimal price()
        +BigDecimal remainingQuantity()
        +BigDecimal quoteAmount()
    }
    class OrderCancelledEvent
    class OrderExpiredEvent
    class OrderRejectedEvent

    DomainEvent <|-- OrderAcceptedEvent
    DomainEvent <|-- OrderTriggeredEvent
    DomainEvent <|-- TradeExecutedEvent
    DomainEvent <|-- TickerUpdateEvent
    DomainEvent <|-- CandleUpdateEvent
    DomainEvent <|-- OrderTerminationEvent
    OrderTerminationEvent <|-- OrderCancelledEvent
    OrderTerminationEvent <|-- OrderExpiredEvent
    OrderTerminationEvent <|-- OrderRejectedEvent
```

| Event Record | `eventType` Discriminator | Description |
|---|---|---|
| `OrderAcceptedEvent` | `ORDER_ACCEPTED` | Emitted when an order passes validation and enters the active order book. |
| `OrderTriggeredEvent` | `ORDER_TRIGGERED` | Emitted when a conditional `STOP_LIMIT` order activates into a resting `LIMIT` order. |
| `TradeExecutedEvent` | `TRADE_EXECUTED` | Emitted on order matching; carries full maker and taker participant snapshots. |
| `TickerUpdateEvent` | `TICKER_UPDATE` | 24-hour rolling ticker price and volume metrics. |
| `CandleUpdateEvent` | `CANDLE_UPDATE` | Real-time OHLCV candlestick bar updates. |
| `OrderCancelledEvent` | `ORDER_CANCELLED` | Emitted when an active order is cancelled. |
| `OrderExpiredEvent` | `ORDER_EXPIRED` | Emitted when an unfilled IOC/FOK order portion expires. |
| `OrderRejectedEvent` | `ORDER_REJECTED` | Emitted when an order fails matching engine or circuit breaker checks. |

### Order Termination Events (OrderTerminationEvent)

`OrderTerminationEvent` is a specialized sealed sub-interface implemented by `OrderCancelledEvent`, `OrderExpiredEvent`, and `OrderRejectedEvent`.

These events carry complete order termination context (`side`, `price`, `remainingQuantity`, `quoteAmount`) to enable **zero-lookup balance unholding** in `wallet-service` without querying secondary databases.

### Kafka Topic Catalog

Defined in `KafkaTopicConstants`:

| Topic Constant | Kafka Topic Name | Payload Type |
|---|---|---|
| `ORDER_COMMANDS` | `trading.order-commands` | `OrderCommand` (`PlaceOrderCommand`, `CancelOrderCommand`) |
| `ORDER_EVENTS` | `trading.order-events` | `DomainEvent` (Order lifecycle events) |
| `TRADES` | `trading.trades` | `TradeExecutedEvent` |
| `MARKET_DATA_TICKS` | `marketdata.ticks` | `TickerUpdateEvent`, `CandleUpdateEvent`, `DepthUpdateEvent` |

---

## Matching Engine Commands (OrderCommand)

Commands submitted to the matching engine implement `sealed interface OrderCommand`:

- **`PlaceOrderCommand`**:
  - Validates order placement constraints across order types (`LIMIT`, `MARKET`, `STOP_LIMIT`).
  - Requires strictly positive quantities and prices (where applicable).
- **`CancelOrderCommand`**:
  - Enforces non-null identifiers (`commandId`, `timestamp`, `orderId`, `userId`, `symbol`).

---

## REST API Envelopes & Error Handling

### Success Response (ApiResponse)

All standard API endpoints wrap payloads in `ApiResponse<T>`:

```json
{
  "data": { ... },
  "pagination": {
    "nextCursor": "MTcyODU1NDQwMDAwMA",
    "hasMore": true
  }
}
```

- When pagination is absent, the `pagination` key is omitted (`@JsonInclude(NON_NULL)`).

### Problem Details (ApiErrorResponse)

Error responses adhere to RFC 7807 Problem Details:

```json
{
  "status": 400,
  "code": "INSUFFICIENT_BALANCE",
  "message": "Insufficient available balance for this operation",
  "timestamp": 1728554400000,
  "path": "/api/v1/orders",
  "traceId": "0af7651916cd43dd8448eb211c80319c",
  "errors": []
}
```

### Error Code Catalog (ErrorCode)

| Error Code | HTTP Status | Category | Default Message |
|---|:---:|---|---|
| `INTERNAL_SERVER_ERROR` | 500 | System | An internal server error occurred |
| `INVALID_INPUT` | 400 | System | Invalid request input or validation failure |
| `RESOURCE_NOT_FOUND` | 404 | System | Requested resource not found |
| `DUPLICATE_RESOURCE` | 409 | System | Resource already exists |
| `RATE_LIMIT_EXCEEDED` | 429 | System | Rate limit exceeded |
| `UNAUTHORIZED` | 401 | Auth | Authentication required or invalid credentials |
| `FORBIDDEN` | 403 | Auth | Access denied |
| `INVALID_CREDENTIALS` | 401 | Auth | Invalid email or password |
| `TOKEN_EXPIRED` | 401 | Auth | Authentication token has expired |
| `INSUFFICIENT_BALANCE` | 400 | Wallet | Insufficient available balance for this operation |
| `WALLET_NOT_FOUND` | 404 | Wallet | Wallet not found for user and asset |
| `ORDER_NOT_FOUND` | 404 | Trading | Order not found |
| `CIRCUIT_BREAKER_TRIGGERED` | 400 | Trading | Order price deviates beyond allowed reference price threshold (±10%) |
| `ORDER_ALREADY_TERMINATED` | 400 | Trading | Order is in terminal state and cannot be modified or cancelled |

---

## Inter-Service DTOs

Synchronous inter-service communication between `trading-service` and `wallet-service` utilizes dedicated request/response records:

- **`ReserveBalanceRequest`** & **`ReserveBalanceResponse`**: Locks user balance prior to matching engine order entry.
- **`ReleaseBalanceRequest`** & **`ReleaseBalanceResponse`**: Releases locked funds back into available balance upon order termination.

---

## Usage & Verification Guide

### Adding Dependency

Include `common` in downstream microservices (`trading-service`, `wallet-service`, etc.) via `build.gradle.kts`:

```kotlin
dependencies {
    implementation(project(":common"))
}
```

### Verification Commands

Run the standard quality and test verification tasks:

```bash
# Apply automatic code formatting
./gradlew :common:spotlessApply

# Run all unit tests and generate JaCoCo coverage report
./gradlew :common:test :common:jacocoTestReport

# Run complete verification (Spotless, Checkstyle, SpotBugs, JaCoCo verification)
./gradlew :common:check
```
