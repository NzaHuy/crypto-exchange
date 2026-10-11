# Trading Service

The **Trading Service** (`trading-service`) is the core execution and order book engine of the Crypto Exchange platform. Operating on sub-microsecond latency budgets, it manages in-memory order books, enforces price-time priority, and guarantees zero garbage collection overhead on the execution hot path.

## Table of Contents

- [Architectural Overview & Single-Threaded Engine Loop](#architectural-overview--single-threaded-engine-loop)
- [3-Tier In-Memory Data Structure](#3-tier-in-memory-data-structure)
  - [1. FastUtil Primitive Red-Black Trees (Price Levels)](#1-fastutil-primitive-red-black-trees-price-levels)
  - [2. Intrusive Doubly Linked Lists (FIFO Price Buckets)](#2-intrusive-doubly-linked-lists-fifo-price-buckets)
  - [3. FastUtil Open Hash Map (O(1) Order Lookup & Cancellation)](#3-fastutil-open-hash-map-o1-order-lookup--cancellation)
- [Fixed-Point Arithmetic & Mathematical Invariants](#fixed-point-arithmetic--mathematical-invariants)
  - [Satoshi Scale (10^8) Representation](#satoshi-scale-108-representation)
  - [Pre-Mutation Overflow Checks (Transactional Safety)](#pre-mutation-overflow-checks-transactional-safety)
  - [Crossed-Book Guardrail (Defense-in-Depth)](#crossed-book-guardrail-defense-in-depth)
- [Core Invariants & Safety Guarantees](#core-invariants--safety-guarantees)
- [Canonical Domain Models](#canonical-domain-models)
- [Package Structure](#package-structure)
- [Testing & Quality Assurance](#testing--quality-assurance)
  - [Testing Strategy](#testing-strategy)
  - [Running Verification Tasks](#running-verification-tasks)
- [References](#references)

---

## Architectural Overview & Single-Threaded Engine Loop

In financial exchanges, database transactions (`SELECT ... FOR UPDATE`) introduce disk I/O, lock contention, and connection pool exhaustion that cap throughput at a few hundred orders per second. `trading-service` implements an **In-Memory Architecture** modeled on the **LMAX Disruptor Pattern**:

```mermaid
flowchart TD
    subgraph Inbound ["Kafka Order Event Stream"]
        KafkaMsg["OrderPlacementCommand\n(Partitioned by Symbol)"]
    end

    subgraph TradingService ["trading-service (:8082)"]
        subgraph EventLoop ["Single-Threaded Trading Actor per Symbol"]
            Dispatcher["Single-Threaded Event Loop\n(Lock-Free, Synchronized-Free)"]
            OrderBook["OrderBook (BTC_USDT)\n- FastUtil RBTreeMap (Bids & Asks)\n- Intrusive PriceBucket (FIFO)\n- FastUtil OpenHashMap (O(1) lookup)"]
        end
    end

    subgraph Outbound ["Downstream Platform Consumers"]
        DepthStream["L2 Market Depth Snapshot\n(WebSocket Broadcast #44)"]
        Trades["TradeExecutionEvents\n(Kafka #22)"]
    end

    KafkaMsg --> Dispatcher
    Dispatcher -->|Deterministic Sequential Processing| OrderBook
    OrderBook -->|L2 Depth Extract| DepthStream
    OrderBook -->|Match Executions| Trades
```

### Key Architectural Tenets:
1. **Single-Threaded Actor per Symbol**: Each trading pair (e.g., `BTC_USDT`) is owned by a dedicated single thread. This completely eliminates locks (`synchronized`, `ReentrantLock`), atomic CAS loops, and context switching overhead.
2. **Zero-GC on Hot Path**: Object allocations during order insertion, traversal, and cancellation are strictly minimized. Primitive collections and intrusive pointers avoid wrapper allocations (`java.util.LinkedList.Node` or boxed `Long`).
3. **Deterministic State Recovery**: The in-memory order book state is fully reconstructed by replaying append-only Kafka event logs from the latest snapshot upon service restart.

---

## 3-Tier In-Memory Data Structure

The resting order book combines three complementary data structures optimized for sub-microsecond lookup, ordered insertion, and $O(1)$ unlinking:

```
[ ORDER BOOK ]
  │
  ├── 1. Long2ObjectRBTreeMap (FastUtil)
  │      └── Price levels ordered by Price Priority:
  │            ├── Bids (Buy): Descending order (Highest price at root)
  │            └── Asks (Sell): Ascending order (Lowest price at root)
  │
  ├── 2. PriceBucket (Intrusive Doubly-Linked List)
  │      └── Resting orders at each price level ordered by Time Priority (FIFO):
  │            └── [Head Order] <---> [Order 2] <---> [Tail Order]
  │
  └── 3. Long2ObjectOpenHashMap (FastUtil)
         └── Direct orderId -> Order reference map for O(1) cancel / retrieval
```

### 1. FastUtil Primitive Red-Black Trees (Price Levels)
- **Class**: `Long2ObjectRBTreeMap<PriceBucket>`
- **Bids**: Custom `LongComparator` `(p1, p2) -> Long.compare(p2, p1)` places the highest buy price at `firstLongKey()`.
- **Asks**: Natural ascending order places the lowest sell price at `firstLongKey()`.
- **Zero Boxing**: Keys are 64-bit primitive `long`, preventing `java.lang.Long` wrapper allocation.
- **Immediate Pruning**: When a `PriceBucket` becomes empty (`isEmpty() == true`), the price level is immediately removed from the tree to maintain minimal tree depth.

### 2. Intrusive Doubly Linked Lists (FIFO Price Buckets)
- **Class**: `PriceBucket`
- Standard Java collections (`java.util.LinkedList`) allocate a new `Node` wrapper object on every insertion.
- `Order` embeds intrusive pointers directly (`prev`, `next`, `parentBucket`).
- **Insertion**: Appending to `tail` requires zero object allocations.
- **Unlink**: Unlinking any order from anywhere in the list executes in $O(1)$ pointer swaps without list traversal.

### 3. FastUtil Open Hash Map (O(1) Order Lookup & Cancellation)
- **Class**: `Long2ObjectOpenHashMap<Order>`
- Provides primitive `long` key indexing without boxing.
- When a user cancels an order, lookup by `orderId` resolves in $O(1)$ time, followed by $O(1)$ intrusive list unlinking.

---

## Fixed-Point Arithmetic & Mathematical Invariants

### Satoshi Scale ($10^8$) Representation
Floating-point primitives (`float`, `double`) adhere to IEEE 754 and introduce rounding discrepancies (e.g., $0.1 + 0.2 = 0.30000000000000004$). `BigDecimal` eliminates precision error but allocates heap objects on every calculation.

`trading-service` adheres to **ADR 0011**:
- All prices and quantities are strictly represented as 64-bit signed integers (`long`) scaled by $10^8$:
  $$\text{Internal Value} = \text{Decimal Value} \times 10^8$$
- Example: $1.00000000\text{ BTC} = 100,000,000L$; $\$60,000.50 = 6,000,050,000,000L$.
- Volume arithmetic uses direct CPU integer instructions (`totalVolume += quantity`) taking ~0.3 nanoseconds with zero GC allocations.

### Pre-Mutation Overflow Checks (Transactional Safety)
In 64-bit signed integer arithmetic, adding numbers beyond `Long.MAX_VALUE` silently wraps into negative numbers.

To guarantee transactional state consistency:
1. `PriceBucket.append` computes `Math.addExact(this.totalVolume, order.getRemainingQuantity())` **before** attaching order pointers or mutating `head`/`tail`.
2. `OrderBook.addRestingOrder` computes `Math.addExact(totalSideVolume, order.getRemainingQuantity())` **before** linking buckets into the Red-Black Tree or hash map.
3. If an overflow is detected, `ArithmeticException` is thrown before any mutation, preserving 100% clean, uncorrupted book state.

### Crossed-Book Guardrail (Defense-in-Depth)
A crossed book occurs when $\text{Best Bid} \ge \text{Best Ask}$. In an exchange, crossing orders must be executed as matches by the matching engine, never allowed to rest on the order book.

`OrderBook.addRestingOrder` enforces defense-in-depth:
- Rejects resting `BUY` order if $\text{price} \ge \text{Best Ask}$ (when $\text{Best Ask} > 0$).
- Rejects resting `SELL` order if $\text{price} \le \text{Best Bid}$ (when $\text{Best Bid} > 0$).
- Violations immediately throw `IllegalArgumentException`.

---

## Core Invariants & Safety Guarantees

| Invariant | Scope | Verification Rule |
| :--- | :--- | :--- |
| **Strict Price Priority** | `OrderBook` | `bids` strictly descending; `asks` strictly ascending; `Best Bid < Best Ask`. |
| **Strict Time Priority (FIFO)** | `PriceBucket` | `head` matches earliest arrival; `tail` matches latest arrival; forward and backward pointers are reciprocal (`n.next.prev == n`). |
| **Aggregate Volume Conservation** | `PriceBucket` | Sum of `order.remainingQuantity` across all linked orders strictly equals `totalVolume`. |
| **Book Volume Conservation** | `OrderBook` | Sum of bucket volumes in `bids` strictly equals `totalBidVolume`; sum in `asks` strictly equals `totalAskVolume`. |
| **Order Count Conservation** | `OrderBook` | Sum of order counts across all price buckets strictly equals `ordersById.size()`. |
| **Zero Ghost Liquidity** | `PriceBucket` | When `orderCount == 0`, `head = null`, `tail = null`, and `totalVolume = 0L` are atomically enforced. |
| **Immediate Level Pruning** | `OrderBook` | A price bucket with `orderCount == 0` is pruned from the Red-Black Tree immediately upon cancellation. |

---

## Canonical Domain Models

All domain classes in package `com.cryptoexchange.trading.orderbook`:

| Class | Type | Description |
| :--- | :--- | :--- |
| `Order` | Mutable Class | Intrusive node storing order attributes and `prev`/`next`/`parentBucket` pointers. |
| `PriceBucket` | Package-Private Class | Intrusive FIFO queue representing liquidity at a single price level. |
| `OrderBook` | Public Class | Top-level manager coordinating bids tree, asks tree, order map, and volume tracking. |
| `PriceLevelView` | Immutable Record | Immutable snapshot of an aggregated price level (`price`, `totalVolume`, `orderCount`). |
| `OrderBookDepth` | Immutable Record | Immutable snapshot of L2 market depth (`symbol`, `bids`, `asks`). |

---

## Package Structure

```
trading-service/src/main/java/com/cryptoexchange/trading/
├── TradingServiceApplication.java      # Spring Boot main entrypoint
├── config/
│   └── ObservationConfig.java          # Micrometer / OpenTelemetry observation setup
└── orderbook/                          # In-memory resting order book engine
    ├── Order.java                      # Intrusive node entity (Zero-GC)
    ├── PriceBucket.java                # Intrusive FIFO queue per price level
    ├── OrderBook.java                  # Dual-sided Red-Black Tree & hash map coordinator
    ├── PriceLevelView.java             # Immutable L2 price level record
    └── OrderBookDepth.java             # Immutable L2 depth snapshot record
```

---

## Testing & Quality Assurance

`trading-service` enforces the repository's strict quality gates: Spotless, Checkstyle (0 warnings), SpotBugs (0 bugs), and JaCoCo code coverage $\ge 90\%$.

### Testing Strategy
- **Unit Tests** (`src/test/java/` ending in `Test`):
  - `PriceBucketTest`: FIFO ordering, intrusive unlink (head, middle, tail, sole order), pre-mutation `Math.addExact` overflow protection, 1 satoshi minimum quantity, pointer reciprocity.
  - `OrderBookTest`: Bid/Ask sorting, duplicate order ID rejection, symbol validation, non-LIMIT/non-GTC rejection, crossed-book rejection, $O(1)$ aggregate volume tracking, and pre-mutation volume overflow checks.
  - `Stress & Bulk Invariant Tests`: Rapid bulk insertion of 1,000 orders across 100 price levels, interleaved randomized cancellations, and continuous invariant validation via `validateInvariants()`.
  - `Domain Model Edge Cases`: Comprehensive validation of `Order`, `PriceLevelView`, and `OrderBookDepth` constructor guardrails and null-safety.

### Running Verification Tasks

```bash
# Run unit tests
./gradlew :trading-service:test

# Generate JaCoCo code coverage report
./gradlew :trading-service:jacocoTestReport

# Verify JaCoCo coverage thresholds (>= 90%)
./gradlew :trading-service:jacocoTestCoverageVerification

# Enforce code formatting with Spotless
./gradlew :trading-service:spotlessCheck
./gradlew :trading-service:spotlessApply

# Enforce Checkstyle & SpotBugs rules
./gradlew :trading-service:checkstyleMain :trading-service:checkstyleTest
./gradlew :trading-service:spotbugsMain :trading-service:spotbugsTest

# Full quality gate verification
./gradlew :trading-service:check
```

---

## References

- [ADR 0011: In-Memory Order Book Data Structures and Fixed-Point Arithmetic](../docs/adr/0011-in-memory-order-book-data-structures-and-fixed-point-arithmetic.md)
- [ADR 0013: Zero-Lombok and Idiomatic Java 21 Conventions](../docs/adr/0013-zero-lombok-and-idiomatic-java-21-conventions.md)
- [Comprehensive Trading Guide (TRADING-EXPLAINED.md)](../TRADING-EXPLAINED.md)
- [Crypto Exchange Root README](../README.md)
