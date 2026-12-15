# Wallet Service

The **Wallet Service** (`wallet-service`) is the core financial ledger and treasury microservice of the Crypto Exchange platform. Operating on port `8083`, it maintains the single source of truth for user balances, executes double-entry bookkeeping journals, guarantees immutable financial audit trails, and provides idempotent fund reservations for trading order lifecycles.

---

## Table of Contents

- [Architectural Overview](#architectural-overview)
- [Double-Entry Bookkeeping Principles](#double-entry-bookkeeping-principles)
  - [The Fundamental Balance Equation](#the-fundamental-balance-equation)
  - [Append-Only Immutability](#append-only-immutability)
- [Ledger Entry Lifecycle & Matrix](#ledger-entry-lifecycle--matrix)
  - [The 8 Canonical Ledger Entry Types](#the-8-canonical-ledger-entry-types)
  - [Balance Flow Diagrams](#balance-flow-diagrams)
- [Database Schema & Data Dictionary](#database-schema--data-dictionary)
  - [1. balances Table](#1-balances-table)
  - [2. ledger_entries Table](#2-ledger_entries-table)
  - [3. transactions Table](#3-transactions-table)
  - [4. processed_events Table](#4-processed_events-table)
  - [5. outbox_events Table](#5-outbox_events-table)
- [Concurrency & Anti-Deadlock Strategies](#concurrency--anti-deadlock-strategies)
  - [1. Deterministic Multi-Asset Lock Ordering](#1-deterministic-multi-asset-lock-ordering)
  - [2. Defense-in-Depth Constraint Enforcement](#2-defense-in-depth-constraint-enforcement)
  - [3. Optimistic Versioning](#3-optimistic-versioning)
- [Testing & Quality Assurance](#testing--quality-assurance)
  - [Integration Test Harness (Testcontainers)](#integration-test-harness-testcontainers)
  - [Running Verification Tasks](#running-verification-tasks)
- [References](#references)

---

## Architectural Overview

Wallet Service implements a clean, event-driven architecture adhering to the **Database-per-Service** pattern. It isolates all financial accounting within `wallet_db` (PostgreSQL 16), ensuring that balance changes are strictly atomic, consistent, and cryptographically auditable.

```mermaid
flowchart TD
    subgraph Clients ["Upstream Services"]
        Trading["Trading Service (:8082)\n(Order Placement / Cancellation)"]
        Settlement["Kafka Settlement Consumer\n(trading.trades, trading.order-events)"]
        Gateway["API Gateway (:8080)\n(User Deposit / Withdrawal)"]
    end

    subgraph WalletService ["wallet-service (:8083)"]
        RestAPI["REST API\n(/balances, /transactions)"]
        InternalAPI["Internal Reservation API\n(/internal/v1/wallets/reserve)"]
        KafkaConsumer["Kafka Event Consumers\n(Trade Settlement)"]

        subgraph CoreEngine ["Wallet Core & Ledger Engine"]
            BalanceMgr["Balance Manager"]
            LedgerJournal["Immutable Ledger Journal"]
            OutboxMgr["Transactional Outbox Publisher"]
        end

        subgraph Storage ["PostgreSQL 16 (wallet_db)"]
            T_Balances[("balances\navailable >= 0, locked >= 0")]
            T_Ledger[("ledger_entries\nappend-only trigger")]
            T_Tx[("transactions\nuser deposit/withdraw")]
            T_Events[("processed_events\nidempotency (PK)")]
            T_Outbox[("outbox_events\nJSONB + partial index")]
        end
    end

    Gateway --> RestAPI
    Trading --> InternalAPI
    Settlement --> KafkaConsumer

    RestAPI --> BalanceMgr
    InternalAPI --> BalanceMgr
    KafkaConsumer --> BalanceMgr

    BalanceMgr --> LedgerJournal
    BalanceMgr --> T_Balances
    LedgerJournal --> T_Ledger
    BalanceMgr --> T_Tx
    BalanceMgr --> T_Outbox
    KafkaConsumer --> T_Events
```

---

## Double-Entry Bookkeeping Principles

In traditional finance and high-assurance cryptocurrency exchanges, balances are never arbitrarily modified without an explicit, immutable paper trail.

### 1. Dual Balancing Legs & Account-Bucket Journaling Model
`wallet-service` couples an **Account-Bucket Journaling Ledger** at the individual account level with **Multi-Party Counterparty Balancing** across operations:

- **Bucket Transfers within an Account (`HOLD_PLACE`, `HOLD_RELEASE`)**:
  When a user places or cancels an order, funds shift between `available` and `locked` buckets within that user's balance row. This preserves the internal total balance invariant:
  $$\Delta \text{Available}_{u, a} + \Delta \text{Locked}_{u, a} = 0 \implies \text{Total Balance}_{u, a} = \text{const}$$

- **Multi-Party Operations (Trade Settlement, Issue #32)**:
  When two counterparties trade, balancing legs share the same `source_id` (the Trade Execution UUID):
  - Buyer: Base currency credited (`TRADE_CREDIT`), Quote currency held funds consumed (`HOLD_CONSUME`).
  - Seller: Base currency held funds consumed (`HOLD_CONSUME`), Quote currency credited (`TRADE_CREDIT`).
  - Fee deduction: Booked via `FEE_DEBIT` against the received asset and offset by `FEE_CREDIT` in the exchange treasury.
  For each asset, the total value change across both participants and the exchange treasury is zero.

- **Exchange Treasury & Clearing Reconciliation**:
  For macroeconomic balance sheet balancing ($\sum \text{Debits} = \sum \text{Credits}$) on external operations (`DEPOSIT`, `WITHDRAWAL`, exchange revenue `FEE_DEBIT`), the system ledger associates offsetting entries to designated platform omnibus balance accounts (e.g., `SYSTEM_OMNIBUS_USER_ID = 00000000-0000-0000-0000-000000000000`), ensuring all entries link to valid account partitions via `fk_ledger_entries_balance`.

### 2. Fund Reservation & Bucket Partition Model
Within each user $u$'s individual currency account for asset $a$, the total balance is partitioned into two disjoint pools:

$$\text{Total Balance}_{u, a} = \text{Available Balance}_{u, a} + \text{Locked Balance}_{u, a}$$

- **Available Balance (`balances.available`)**: Funds free to be withdrawn, transferred, or placed into new trading orders.
- **Locked Balance (`balances.locked`)**: Funds reserved (held) for active open orders. These funds cannot be withdrawn or double-spent on other orders.
- **Invariant**: Both pools must always satisfy non-negativity:
  $$\text{Available} \ge 0 \quad \land \quad \text{Locked} \ge 0$$
  This invariant is enforced at the database engine level via `CHECK (available >= 0)` and `CHECK (locked >= 0)`.

### 3. Append-Only Immutability
The `ledger_entries` table represents the immutable double-entry journal. Every financial movement produces one or more journal entries recording:
- Exact decimal amount (`amount > 0`).
- Direction (`CREDIT` or `DEBIT`).
- Post-transaction snapshots (`balance_after`, `locked_after`).
- Originating business operation (`source_type`, `source_id`).

> [!IMPORTANT]
> `ledger_entries` is strictly append-only. No `updated_at` column exists. Any `UPDATE`, `DELETE`, or `TRUNCATE` statement executed against `ledger_entries` is immediately aborted by PostgreSQL triggers `trg_ledger_entries_immutable` and `trg_ledger_entries_immutable_truncate`.

---

## Ledger Entry Lifecycle & Matrix

### Ledger entry types

| Entry Type | Triggering Operation | Impact on `available` | Impact on `locked` | `source_type` | `source_id` |
| :--- | :--- | :---: | :---: | :--- | :--- |
| `DEPOSIT` | Confirmed blockchain / fiat deposit | $+\text{amount}$ | $0$ | `BLOCKCHAIN_TX` / `FIAT_GATEWAY` | Tx Hash / Provider ID |
| `WITHDRAWAL` | Confirmed user withdrawal request | $-\text{amount}$ | $0$ | `WITHDRAWAL_REQUEST` | Transaction UUID |
| `HOLD_PLACE` | New order placed by user | $-\text{amount}$ | $+\text{amount}$ | `ORDER` | Order UUID |
| `HOLD_RELEASE` | Synchronous release of an order hold | $+\text{amount}$ | $-\text{amount}$ | `ORDER` | Order UUID |
| `HOLD_RELEASE` | Kafka settlement releases a terminal order's residual hold | $+\text{amount}$ | $-\text{amount}$ | `ORDER_SETTLEMENT` | Order UUID |
| `HOLD_RELEASE` | Price improvement on a partial fill | $+\text{amount}$ | $-\text{amount}$ | `TRADE` | Trade UUID |
| `HOLD_CONSUME` | Order filled during trade match | $0$ | $-\text{amount}$ | `TRADE` | Trade UUID / Match ID |
| `TRADE_CREDIT` | User receives asset from executed trade | $+\text{amount}$ | $0$ | `TRADE` | Trade UUID / Match ID |
| `TRADE_DEBIT` | User gives up asset from executed trade | $-\text{amount}$ | $0$ | `TRADE` | Trade UUID / Match ID |
| `FEE_DEBIT` | Trading / withdrawal fee deducted | $-\text{amount}$ | $0$ | `TRADE` / `WITHDRAWAL` | Trade / Tx UUID |
| `FEE_CREDIT` | Exchange treasury receives a trading fee | $+\text{amount}$ | $0$ | `TRADE` | Trade UUID |

### Balance Flow Diagrams

#### 1. Order Lifecycle (Placement $\rightarrow$ Match $\rightarrow$ Cancellation)

```mermaid
sequenceDiagram
    autonumber
    actor Trader as User
    participant Trading as Trading Service
    participant Wallet as Wallet Service
    participant DB as wallet_db

    Note over Trader,DB: 1. Order Placement (e.g., BUY BTC with 10,000 USDT)
    Trader->>Trading: POST /orders (Limit Buy 0.1 BTC @ 100,000 USDT)
    Trading->>Wallet: POST /internal/v1/wallets/reserve (Hold 10,000 USDT)
    Wallet->>DB: UPDATE balances (available -= 10,000, locked += 10,000)
    Wallet->>DB: INSERT ledger_entries (HOLD_PLACE, amount: 10,000)
    Wallet-->>Trading: 200 OK (Reservation Confirmed)

    Note over Trader,DB: 2a. Order Filled (Partial or Full Execution)
    Trading->>Wallet: Kafka event: trade.executed (0.05 BTC filled for 5,000 USDT)
    Wallet->>DB: UPDATE balances (locked -= 5,000 USDT)
    Wallet->>DB: INSERT ledger_entries (HOLD_CONSUME, amount: 5,000 USDT)
    Wallet->>DB: UPDATE balances (available += 0.05 BTC)
    Wallet->>DB: INSERT ledger_entries (TRADE_CREDIT, amount: 0.05 BTC)
    Wallet->>DB: UPDATE balances (available -= 5 USDT fee)
    Wallet->>DB: INSERT ledger_entries (FEE_DEBIT, amount: 5 USDT)

    Note over Trader,DB: 2b. Order Cancelled (Remaining 5,000 USDT Unlocked)
    Trader->>Trading: DELETE /orders/{orderId}
    Trading->>Wallet: POST /internal/v1/wallets/release (Release 5,000 USDT)
    Wallet->>DB: UPDATE balances (locked -= 5,000, available += 5,000)
    Wallet->>DB: INSERT ledger_entries (HOLD_RELEASE, amount: 5,000)
    Wallet-->>Trading: 200 OK (Funds Released)
```

---

## Database Schema & Data Dictionary

Schema definitions reside in [`V1__init.sql`](src/main/resources/db/migration/V1__init.sql). All primary keys are UUID v7 identifiers generated by the application layer.

### 1. `balances` Table
Stores current real-time ledger balance snapshots per user per currency asset.

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY NOT NULL` | Application-generated UUID v7 |
| `user_id` | `UUID` | `NOT NULL` | User identifier from Auth Service |
| `asset` | `VARCHAR(10)` | `NOT NULL` | Asset currency code (e.g. `BTC`, `USDT`, `ETH`) |
| `available` | `NUMERIC(32,8)` | `NOT NULL DEFAULT 0 CHECK (available >= 0)` | Funds free for trade/withdrawal |
| `locked` | `NUMERIC(32,8)` | `NOT NULL DEFAULT 0 CHECK (locked >= 0)` | Funds held for open resting orders |
| `version` | `BIGINT` | `NOT NULL DEFAULT 0` | Optimistic locking revision counter |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Row creation timestamp (UTC) |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last modification timestamp (UTC) |

- **Unique Constraint**: `uq_balances_user_asset UNIQUE (user_id, asset)` guarantees exactly one balance row per currency per user.
- **Index**: `idx_balances_user ON balances(user_id)` for high-speed balance lookups by user.

### 2. `ledger_entries` Table
Immutable, append-only double-entry financial journal.

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY NOT NULL` | Unique entry UUID v7 |
| `user_id` | `UUID` | `NOT NULL` | User identifier |
| `asset` | `VARCHAR(10)` | `NOT NULL` | Asset currency code |
| `entry_type` | `VARCHAR(50)` | `NOT NULL CHECK (entry_type IN (...))` | Ledger movement classification |
| `amount` | `NUMERIC(32,8)` | `NOT NULL CHECK (amount > 0)` | Transaction quantity (strictly positive) |
| `direction` | `VARCHAR(10)` | `NOT NULL CHECK (direction IN ('CREDIT', 'DEBIT'))` | Accounting flow direction |
| `balance_after` | `NUMERIC(32,8)` | `NOT NULL` | Snapshot of `available` balance post-transaction |
| `locked_after` | `NUMERIC(32,8)` | `NOT NULL` | Snapshot of `locked` balance post-transaction |
| `source_type` | `VARCHAR(50)` | `NOT NULL` | Originating subsystem (`ORDER`, `TRADE`, `BLOCKCHAIN_TX`, etc.) |
| `source_id` | `VARCHAR(100)` | `NOT NULL` | Identifier of source entity (Order UUID, Trade UUID, Tx Hash) |
| `description` | `TEXT` | `NULL` | Human-readable audit description |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Time the ledger entry was posted (UTC) |

- **Foreign Key**: `CONSTRAINT fk_ledger_entries_balance FOREIGN KEY (user_id, asset) REFERENCES balances(user_id, asset)` prevents orphan journal entries.
- **Immutability Trigger**:
  ```sql
  CREATE TRIGGER trg_ledger_entries_immutable
  BEFORE UPDATE OR DELETE ON ledger_entries
  FOR EACH ROW
  EXECUTE FUNCTION prevent_ledger_entry_mutation();
  ```
- **Indexes**:
  - `idx_ledger_entries_user_asset ON ledger_entries(user_id, asset, created_at DESC)`: Optimizes user audit trail pagination.
  - `idx_ledger_entries_source ON ledger_entries(source_type, source_id)`: Enables reverse lookup from order/trade ID to ledger entries.

### 3. `transactions` Table
User-facing deposit and withdrawal history.

| Column | Type | Constraints | Description |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY NOT NULL` | Transaction identifier |
| `user_id` | `UUID` | `NOT NULL` | User identifier |
| `type` | `VARCHAR(20)` | `NOT NULL CHECK (type IN ('DEPOSIT', 'WITHDRAWAL'))` | External cash flow type |
| `asset` | `VARCHAR(10)` | `NOT NULL` | Currency symbol |
| `amount` | `NUMERIC(32,8)` | `NOT NULL CHECK (amount > 0)` | Requested amount |
| `fee` | `NUMERIC(32,8)` | `NOT NULL DEFAULT 0` | Network or withdrawal fee |
| `status` | `VARCHAR(20)` | `NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'CANCELLED'))` | Processing status |
| `tx_hash` | `VARCHAR(255)` | `NULL` | Blockchain transaction hash |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Creation timestamp |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT CURRENT_TIMESTAMP` | Last status update timestamp |

### 4. `processed_events` Table
Consumer deduplication table preventing duplicate financial processing under Kafka at-least-once message delivery.

- **Primary Key**: `(event_id, consumer_group)` ensures strict idempotency.

### 5. `outbox_events` Table
Transactional Outbox pattern ensuring reliable asynchronous event publishing to Kafka without dual-write race conditions.

- **Partial Index**: `CREATE INDEX idx_outbox_events_pending ON outbox_events(created_at ASC) WHERE status = 'PENDING';` guarantees sub-millisecond polling queries regardless of table size.

### 6. `order_settlements` Table

Tracks cumulative settled quantity, reservation debits from trades, and the terminal cumulative fill quantity when known. Wallet updates this row within the transaction that posts journal entries and claims the event.

---

## Concurrency & Anti-Deadlock Strategies

High-frequency trade settlement and concurrent deposit/hold operations present significant concurrency risks:

### 1. Deterministic account lock ordering
Settlement locks all affected balance rows in ascending `balances.id` order before posting journal entries. Receiving accounts are provisioned in a consistent owner and asset order before any balance locks are taken.

The `wallet-settlement` consumer group reads committed events from `trading.trades` and `trading.order-events`. Each event's idempotency record and balance changes commit together. Processing failures are retried without advancing the offset past the failed record. Set `WALLET_SETTLEMENT_CONCURRENCY` to match the topic partition count per deployment. It defaults to six, matching the local Kafka topology.

The two topics can arrive in either order. Cancellation and expiration events carry the order's cumulative filled quantity. A rejection signals zero fills and releases the reservation immediately. Wallet records that quantity in `order_settlements` and waits to release the residual hold until all preceding fills are settled. A terminal trade releases any unused reservation, including market buy excess and rounding residuals.

For older BUY termination events, Wallet uses the reservation and settled fills to recover the original limit quantity when uniquely determined. For ambiguous historical limit orders it can release the reported quote amount minus any prior internal release, which may leave a rounding residual for reconciliation. After processing an ambiguous termination, even when its safe release rounds to zero, further internal release requests are rejected while the terminal fill quantity is unknown, to avoid consuming funds for outstanding trades. An older market BUY expiration without a filled quantity or quote amount requires reconciliation before the consumer can advance past it.

### 2. Defense-in-Depth Constraint Enforcement
Even in the event of an application logic bug or race condition attempting simultaneous overdrafts, the PostgreSQL database engine acts as the ultimate guardrail:
- `UPDATE balances SET available = available - :amount` automatically aborts with a constraint violation (`chk_balances_available_non_negative`) if available balance would drop below zero.
- Test `WalletFinancialConstraintsIT.fc12_concurrencyGuardrail_preventsOverdraftUnderRaceCondition` executes 10 concurrent threads attempting 200% overdraft, verifying that exactly 100% of available funds are deducted and the balance never drops below zero.

### 3. Optimistic Versioning
The `version` column enables optimistic concurrency control (`@Version`) for lower-contention balance operations, detecting mid-flight conflicts and rolling back dirty writes cleanly.

---

## Testing & Quality Assurance

Wallet Service enforces 100% compliance with repository quality standards: Zero-Lombok, Java 21, Checkstyle, SpotBugs, and JaCoCo coverage.

### Integration Test Harness (Testcontainers)

All integration tests inherit from [`AbstractWalletIT`](src/integrationTest/java/com/cryptoexchange/wallet/AbstractWalletIT.java):
- **Singleton Container**: Manages a shared PostgreSQL 16 Testcontainer (`timescale/timescaledb:2.16.1-pg16`) with automated detection and reuse of local development PostgreSQL on port 5432.
- **Hermetic Isolation**: Automatically truncates tables between test runs in clean dependency order (`TRUNCATE ... CASCADE`).

### Test Suites
- **[`WalletFlywayMigrationIT`](src/integrationTest/java/com/cryptoexchange/wallet/WalletFlywayMigrationIT.java)**:
  - Validates successful execution of Flyway `V1__init.sql`.
  - Verifies presence of the wallet tables, composite indexes (`uq_balances_user_asset`, `idx_ledger_entries_user_asset`), foreign keys (`fk_ledger_entries_balance`), triggers (`trg_ledger_entries_immutable`, `trg_ledger_entries_immutable_truncate`), and partial indexes.
- **[`WalletFinancialConstraintsIT`](src/integrationTest/java/com/cryptoexchange/wallet/WalletFinancialConstraintsIT.java)**:
  - `fc01`: Negative available balance rejection.
  - `fc02`: Negative locked balance rejection.
  - `fc03`: PostgreSQL trigger blocks `UPDATE` on `ledger_entries`.
  - `fc04`: PostgreSQL trigger blocks `DELETE` on `ledger_entries`.
  - `fc04b`: PostgreSQL trigger blocks `TRUNCATE` on `ledger_entries`.
  - `fc05`: Non-positive amount rejection in ledger journal (parameterized).
  - `fc06`: Foreign key rejects orphan ledger rows without a balance entry.
  - `fc07`: Composite unique constraint rejects duplicate `(user_id, asset)` pairs.
  - `fc08`: Rejects invalid `entry_type` and `direction` values.
  - `fc09`: Kafka consumer deduplication idempotency validation.
  - `fc10`: Outbox events valid status validation.
  - `fc11`: Transactions table positive amount and enum validations.
  - `fc12`: Concurrency guardrail preventing race condition overdraft on `(user_id, asset)`.
  - `fc13`: Concurrency guardrail proving zero deadlocks under thread-bound concurrent multi-asset updates using deterministic `asset ASC` lock ordering (`TransactionTemplate`).

### Running Verification Tasks

```bash
# Run unit tests
./gradlew :wallet-service:test

# Run Testcontainers integration tests
./gradlew :wallet-service:integrationTest

# Enforce Google Java Format style
./gradlew :wallet-service:spotlessCheck
./gradlew :wallet-service:spotlessApply

# Run static analysis (Checkstyle & SpotBugs)
./gradlew :wallet-service:checkstyleMain :wallet-service:checkstyleTest :wallet-service:checkstyleIntegrationTest
./gradlew :wallet-service:spotbugsMain :wallet-service:spotbugsTest :wallet-service:spotbugsIntegrationTest

# Run JaCoCo code coverage verification
./gradlew :wallet-service:jacocoTestCoverageVerification

# Full quality gate verification
./gradlew :wallet-service:check
```

---

## References

- [Crypto Exchange Root README](../README.md)
- [Common Module Documentation](../common/README.md)
- [ADR-0006: Flyway Database Migrations and Base Schema Design](../docs/adr/0006-flyway-database-migrations-and-schema-design.md)
- [Core Data Model Design](../docs/design/issues/06-data-model-design.md)
