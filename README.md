# Crypto Exchange

An end-to-end cryptocurrency spot trading exchange platform engineered with production-grade financial best practices, event-driven microservices, sub-microsecond matching engine principles, double-entry bookkeeping, and a strict 90% test coverage quality gate.

---

## Table of Contents

- [Architectural Overview](#architectural-overview)
  - [System Topology & Container Architecture](#system-topology--container-architecture)
  - [Financial Order & Settlement Flow](#financial-order--settlement-flow)
- [Module Directory Index & Responsibility Matrix](#module-directory-index--responsibility-matrix)
- [Financial-Grade Engineering Principles](#financial-grade-engineering-principles)
- [Local Development & Docker Compose Runbook](#local-development--docker-compose-runbook)
  - [Prerequisites](#prerequisites)
  - [Tiered Infrastructure Launch](#tiered-infrastructure-launch)
  - [Infrastructure Ports & Credentials Reference](#infrastructure-ports--credentials-reference)
  - [Healthcheck Verification](#healthcheck-verification)
- [Build, Test & Quality Gates](#build-test--quality-gates)
  - [Standard Build Commands](#standard-build-commands)
  - [JaCoCo 90% Quality Gate Enforcement](#jacoco-90-quality-gate-enforcement)
  - [Code Quality & Pre-Commit Hook](#code-quality--pre-commit-hook)
- [Architecture Decision Records (ADRs)](#architecture-decision-records-adrs)

---

## Architectural Overview

The platform is designed around the **Database-per-Service** pattern, decoupling critical business boundaries to guarantee fault tolerance, independent horizontal scaling, and strict perimeter isolation.

### System Topology & Container Architecture

```mermaid
flowchart TD
    Client["Client Devices\n(Web / Mobile / Trading Bots)"]

    subgraph Perimeter ["Security Perimeter"]
        Gateway["API Gateway (:8080)\nSpring Cloud Gateway (Netty)\n- RS256 JWT Stateless Verification\n- Request Sanitization & Rate Limiting\n- WebSocket Proxy & JSON-RPC Handler\n- Perimeter Isolation (/internal/** blocked)"]
    end

    subgraph Services ["Internal Microservice Network"]
        Auth["auth-service (:8081)\n- Identity, Credentials & Audit\n- RS256 JWT Authority\n- SHA-256 Hashed Refresh Tokens"]
        Trading["trading-service (:8082)\n- Single-Threaded Actor per Symbol\n- FastUtil In-Memory Order Book\n- Satoshi Fixed-Point Math (10^8)"]
        Wallet["wallet-service (:8083)\n- Double-Entry Ledger Journal\n- Pre-Trade Fund Holds & Reservation\n- Post-Trade Settlement Engine"]
        Market["market-data-service (:8084)\n- Binance WS Combined Ingestion\n- Reference Index & Circuit Breakers\n- Continuous K-line Aggregates"]
        Common["common Module\n- Shared Domain Events & Contracts\n- FixedPoint Utility Primitives\n- RFC 7807 Error Models & Envelopes"]
    end

    subgraph DataStorage ["Data & Cache Infrastructure"]
        PostgresAuth[("PostgreSQL 16\nauth_db\n(Users, Refresh Tokens)")]
        PostgresWallet[("PostgreSQL 16\nwallet_db\n(Balances, Immutable Ledger)")]
        TimescaleDB[("TimescaleDB\nmarketdata_db\n(OHLCV Candles)")]
        RedisCache[("Redis 7.2\nCache & Sequences\n(Tickers, Monotonic Guard)")]
    end

    subgraph MessageBroker ["Event Streaming Pipeline"]
        Kafka["Apache Kafka 3.8 (KRaft Mode)\nTopics: order.events, trade.events,\nmarketdata.trades, wallet.events"]
    end

    subgraph ObservabilityStack ["Observability Tier (LGPM Stack)"]
        Prometheus["Prometheus (:9090)\nMetrics Scraper"]
        Grafana["Grafana (:3000)\nDashboards"]
        Loki["Loki (:3100) & Promtail (:9080)\nStructured Logs"]
        Jaeger["Jaeger (:16686 / :4318)\nOTLP Distributed Traces"]
    end

    Client -->|"HTTPS / WSS (:8080)"| Gateway
    Gateway -->|"REST /api/v1/auth/**"| Auth
    Gateway -->|"REST /api/v1/trading/**"| Trading
    Gateway -->|"REST /api/v1/wallet/**"| Wallet
    Gateway -->|"REST /api/v1/market/**"| Market

    Auth --> PostgresAuth
    Wallet --> PostgresWallet
    Market --> TimescaleDB
    Market --> RedisCache

    Trading -.->|"POST /internal/v1/wallets/reserve"| Wallet
    Trading -->|"Publish TradeExecuted"| Kafka
    Kafka -->|"Consume Settlement"| Wallet
    Market -->|"Publish Market Feeds"| Kafka

    Services -.->|"Metrics & OTLP Spans"| ObservabilityStack
```

### Financial Order & Settlement Flow

To prevent double-spending and ensure auditability, financial funds follow a strict two-phase commit pattern: funds are reserved (locked) prior to order entry, matched on the in-memory engine, and settled asynchronously into an immutable double-entry ledger upon trade execution.

```mermaid
sequenceDiagram
    autonumber
    actor Trader as Trader (Client)
    participant GW as API Gateway (:8080)
    participant TS as Trading Service (:8082)
    participant WS as Wallet Service (:8083)
    participant ME as In-Memory OrderBook
    participant KF as Apache Kafka
    participant DB as wallet_db (PostgreSQL)

    Trader->>GW: POST /api/v1/trading/orders (Place Buy Order)
    Note over GW: Statelessly verifies RS256 JWT claims<br/>Injects sanitized X-User-Id header
    GW->>TS: Forward PlaceOrderCommand
    
    TS->>WS: POST /internal/v1/wallets/reserve (Hold Quote Currency)
    Note over WS,DB: Balance Check:<br/>available >= amount * price<br/>available -= lockAmount; locked += lockAmount
    WS->>DB: Atomic Update & Append HOLD_PLACE Ledger Entry
    WS-->>TS: Reservation Confirmed (Hold ID)

    TS->>ME: Submit Order to In-Memory OrderBook (BTC_USDT)
    Note over ME: Price-Time Priority Matching<br/>Satoshi Fixed-Point Math (10^8)<br/>Zero-GC Hot Path Execution
    
    alt Match Found (Trade Executed)
        ME->>TS: Generate Trade Matches (Maker / Taker)
        TS->>KF: Publish TradeExecutedEvent (Outbox pattern)
        KF->>WS: Consume TradeExecutedEvent
        Note over WS,DB: Double-Entry Settlement:<br/>1. Deduct Locked Base/Quote<br/>2. Credit Purchased Asset<br/>3. Deduct Trading Fee<br/>4. Append TRADE_DEBIT, TRADE_CREDIT, FEE_DEBIT
        WS->>DB: Atomic Settlement Transaction
    else Resting Order (No Immediate Match)
        ME-->>TS: Order Enqueued in PriceBucket (FIFO)
        TS-->>GW: Order Accepted (NEW / OPEN)
        GW-->>Trader: 201 Created (Order Response)
    end
```

---

## Module Directory Index & Responsibility Matrix

The repository is organized as a Gradle multi-project build comprising 6 specialized submodules:

| Module | Port | Core Technologies | Data Ownership & Responsibilities | Quality Gate |
| :--- | :---: | :--- | :--- | :---: |
| [`common`](common/README.md) | N/A | Java 21 Records, Jackson, Jakarta Validation | Canonical domain contracts, value objects (`Asset`, `Symbol`), `FixedPoint` math, sealed `DomainEvent` hierarchy, REST envelopes (`ApiResponse`, `ApiErrorResponse`). | **90% JaCoCo**<br/>Zero-Lombok |
| [`api-gateway`](api-gateway/README.md) | `8080` | Spring Cloud Gateway, Netty WebFlux, JJWT | Single public ingress, RS256 JWT signature verification, header sanitization, rate limiting, JSON-RPC WebSocket proxy, zero-trust internal route blocking (`/internal/**`). | **90% JaCoCo**<br/>Zero-Lombok |
| [`auth-service`](auth-service/README.md) | `8081` | Spring Boot 3.3, PostgreSQL 16, Flyway, BCrypt | Identity provider, user registration, constant-time credential validation, RS256 token issuance, SHA-256 hashed refresh token rotation, OWASP attack defense. | **90% JaCoCo**<br/>Zero-Lombok |
| [`trading-service`](trading-service/README.md) | `8082` | LMAX Disruptor, FastUtil Primitives, Red-Black Tree | In-memory Order Book (`OrderBook`, `PriceBucket`), price-time priority matching engine, Satoshi-scale fixed-point invariants, single-threaded execution actor per symbol. | **90% JaCoCo**<br/>Zero-Lombok |
| [`wallet-service`](wallet-service/README.md) | `8083` | PostgreSQL 16, Flyway Migrations, Spring Data JPA | Double-entry bookkeeping engine, multi-currency balance isolation, idempotent fund reservations, append-only immutable ledger journal (`ledger_entries`). | **Baseline**<br/>Zero-Lombok |
| [`market-data-service`](market-data-service/README.md) | `8084` | Virtual Threads, TimescaleDB, Redis 7.2 | Real-time Binance WebSocket combined stream ingestion, 23h50m proactive rollover, Anti-Corruption Layer, continuous OHLCV aggregates, circuit breaker reference pricing. | **90% JaCoCo**<br/>Zero-Lombok |

---

## Financial-Grade Engineering Principles

1. **Zero-Lombok & Idiomatic Java 21 ([ADR 0013](docs/adr/0013-zero-lombok-and-idiomatic-java-21-conventions.md))**:
   - Zero Lombok dependencies across all modules.
   - Immutable data carriers use native Java 21 `record`.
   - Explicit constructors and Spring Framework 6 constructor injection for all dependencies.
2. **Fixed-Point Arithmetic ([ADR 0011](docs/adr/0011-in-memory-order-book-data-structures-and-fixed-point-arithmetic.md))**:
   - All internal prices and quantities use 64-bit signed integers scaled by $10^8$ (Satoshi scale).
   - Eliminates IEEE 754 floating-point inaccuracies, non-deterministic rounding errors, and object allocation overhead.
3. **Double-Entry Bookkeeping & Symmetrical Balance Equation**:
   - Every balance modification produces an immutable, append-only `ledger_entries` record.
   - Enforces database-level constraints: `available >= 0`, `locked >= 0`, `version` optimistic locking, and deterministic multi-asset lock ordering.
4. **Zero-Trust Network Perimeter ([ADR 0007](docs/adr/0007-gateway-route-configuration-and-internal-isolation.md))**:
   - Inter-service endpoints (`/internal/**`) are exclusively accessible within internal network boundaries.
   - The API Gateway executes ingress sanitization, drops spoofed proxy headers, and rejects external access to privileged internal endpoints with `403 Forbidden`.

---

## Local Development & Docker Compose Runbook

The platform utilizes Docker Compose profiles to optimize local developer machine resource utilization.

### Prerequisites

- **Java**: OpenJDK 21 (LTS) or higher
- **Container Runtime**: Docker Desktop or Docker Engine 24.0+ with Compose V2
- **RAM**: Minimum 8GB (Recommended 16GB for full observability stack)

### Environment Configuration

Initialize the local environment variables from the template before launching containers:

```bash
# Initialize local development environment variables
cp .env.example .env
```

### Tiered Infrastructure Launch

Run the commands corresponding to your development requirements:

#### Tier 1 — Minimal Core Stack (Recommended for Local Dev)
Launches TimescaleDB/PostgreSQL, Redis, and Apache Kafka (KRaft mode). Consumes ~1.5GB RAM.

```bash
docker compose up -d
```

#### Tier 2 — Core + Developer Tools
Adds **Kafka UI** at port `8085` for inspecting topics, consumer groups, and messages.

```bash
docker compose --profile tools up -d
```

#### Tier 3 — Full Observability Stack (Production-like)
Adds Prometheus, Grafana, Loki, Promtail, Jaeger, and database/Kafka exporters.

```bash
docker compose --profile observability up -d
```

#### Stopping Infrastructure

```bash
# Stop and retain volumes
docker compose down

# Stop and wipe database/kafka volumes for a clean slate
docker compose down -v
```

### Infrastructure Ports & Credentials Reference

| Service | Container Name | Host Port | Internal Port | Default Credentials |
| :--- | :--- | :---: | :---: | :--- |
| **PostgreSQL 16** | `crypto-postgres` | `5432` | `5432` | User: `crypto_admin`<br/>Password: `crypto_secret`<br/>DBs: `auth_db`, `wallet_db`, `trading_db`, `marketdata_db` |
| **Redis 7.2** | `crypto-redis` | `6379` | `6379` | No auth (Local dev) |
| **Kafka (KRaft)** | `crypto-kafka` | `9092` | `29092` | Internal listener: `kafka:29092` |
| **Kafka UI** | `crypto-kafka-ui` | `8085` | `8080` | Anonymous (`tools` profile) |
| **Prometheus** | `crypto-prometheus` | `9090` | `9090` | Anonymous (`observability` profile) |
| **Grafana** | `crypto-grafana` | `3000` | `3000` | Anonymous Admin (`observability` profile) |
| **Loki** | `crypto-loki` | `3100` | `3100` | Ready endpoint: `/ready` (`observability` profile) |
| **Jaeger UI** | `crypto-jaeger` | `16686` | `16686` | OTLP HTTP: `4318`, gRPC: `4317` |

### Healthcheck Verification

Verify that all required containers report `healthy`:

```bash
docker compose ps
```

---

## Build, Test & Quality Gates

The project enforces automated code quality and test coverage checks through Gradle convention plugins.

### Standard Build Commands

```bash
# Assemble all project modules and libraries
./gradlew assemble

# Compile and build entire multi-project
./gradlew build

# Format code using Spotless (Google Java Format AOSP 4-space mode)
./gradlew spotlessApply

# Run static analysis (Checkstyle, SpotBugs, Spotless)
./gradlew spotlessCheck checkstyleMain spotbugsMain --parallel

# Execute unit tests and JaCoCo coverage verification (fast feedback, <30s)
./gradlew test jacocoTestReport jacocoTestCoverageVerification --parallel

# Execute integration tests (requires Docker runtime)
./gradlew integrationTest --parallel

# Execute full verification pipeline (all quality gates, lints, unit & IT tests)
./gradlew check

# Build executable service JARs
./gradlew bootJar
```

### JaCoCo 90% Quality Gate Enforcement

Per [ADR 0017](docs/adr/0017-enforcing-90-percent-test-coverage-quality-gate.md), every submodule is verified against a strict **90% coverage threshold**:

- **Line Coverage (`LINE`)**: $\ge 90.0\%$
- **Instruction Coverage (`INSTRUCTION`)**: $\ge 90.0\%$
- **Verification Rule**: Automated in `buildSrc/src/main/kotlin/crypto.java-conventions.gradle.kts`. Fails the build if any service falls below 90%.

### Code Quality & Pre-Commit Hook

Install the native Git pre-commit hook to prevent secret leaks and formatting issues before commits are staged:

```bash
./gradlew installGitHooks
```

The hook automatically runs `gitleaks protect --staged` and `./gradlew spotlessCheck` on staged changes.

---

## Architecture Decision Records (ADRs)

Key architectural design choices, constraints, and trade-offs are documented under `docs/adr/`:

- [ADR 0001: Gradle Multi-Project Build Tool](docs/adr/0001-gradle-multi-project-build-tool.md)
- [ADR 0002: GitHub Actions CI Pipeline](docs/adr/0002-github-actions-ci-pipeline.md)
- [ADR 0003: Code Quality and Formatting Strategy](docs/adr/0003-code-quality-and-formatting-strategy.md)
- [ADR 0004: Docker Compose Infrastructure](docs/adr/0004-docker-compose-infrastructure.md)
- [ADR 0005: Common Module Contracts and Event Schemas](docs/adr/0005-common-module-contracts-and-event-schemas.md)
- [ADR 0006: Flyway Database Migrations and Base Schema Design](docs/adr/0006-flyway-database-migrations-and-schema-design.md)
- [ADR 0007: Gateway Route Configuration and Internal API Isolation](docs/adr/0007-gateway-route-configuration-and-internal-isolation.md)
- [ADR 0008: Binance WebSocket Client Architecture and Rollover Strategy](docs/adr/0008-binance-websocket-client-and-rollover-strategy.md)
- [ADR 0009: Observability Stack Infrastructure](docs/adr/0009-observability-stack.md)
- [ADR 0010: Structured Logging, Tracing and Dashboard Instrumentation](docs/adr/0010-application-logging-tracing-and-dashboard-instrumentation.md)
- [ADR 0011: In-Memory Order Book Data Structures and Fixed-Point Arithmetic](docs/adr/0011-in-memory-order-book-data-structures-and-fixed-point-arithmetic.md)
- [ADR 0012: User Registration, Password Security, and Auditing in Auth Service](docs/adr/0012-user-registration-password-security-and-auditing.md)
- [ADR 0013: Zero-Lombok Policy and Idiomatic Java 21 Conventions](docs/adr/0013-zero-lombok-and-idiomatic-java-21-conventions.md)
- [ADR 0014: API Gateway Cross-Origin Resource Sharing (CORS) Configuration](docs/adr/0014-gateway-cors-configuration.md)
- [ADR 0015: RS256 JWT Issuance and Hashed Refresh Token Storage](docs/adr/0015-rs256-jwt-issuance-and-refresh-token-storage.md)
- [ADR 0016: Internal Authentication Filter and User Profile Management](docs/adr/0016-internal-authentication-and-user-profile-management.md)
- [ADR 0017: Mandatory 90% Code Coverage Quality Gate for Financial Systems](docs/adr/0017-enforcing-90-percent-test-coverage-quality-gate.md)
