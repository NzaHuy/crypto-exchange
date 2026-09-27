# Crypto Exchange

An end-to-end cryptocurrency spot trading exchange MVP demonstrating microservices architecture, real-time data processing, event-driven design, and a production-grade matching engine.

## Architecture Overview

The system consists of 5 Spring Boot backend services and a shared library in a Gradle multi-project layout:

- **API Gateway** ([`api-gateway`](api-gateway/README.md)): Spring Cloud Gateway on Netty, handling authentication, routing, rate limiting, and WebSocket proxying.
- **Auth Service** (`auth-service`): User registration, RS256 JWT issuance, and TOTP 2FA.
- **Trading Service** (`trading-service`): Order management and LMAX Disruptor-based matching engine (price-time priority).
- **Wallet Service** (`wallet-service`): Double-entry ledger balance management, pre-trade holds, and post-trade settlement.
- **Market Data Service** (`market-data-service`): Ingestion from Binance public streams, TimescaleDB OHLCV aggregates, and Redis cache.
- **Common Module** (`common`): Shared immutable event records, domain enums, error models, and constants.

## Tech Stack

- **Language & Framework**: Java 21, Spring Boot 3.3.x, Spring Cloud 2023.0.x
- **Build Tool**: Gradle Multi-Project with Kotlin DSL and Version Catalog (`gradle/libs.versions.toml`)
- **Messaging**: Apache Kafka (KRaft)
- **Databases**: PostgreSQL, TimescaleDB, Redis
- **Observability**: Prometheus, Grafana, Loki, Promtail, Jaeger
