# API Gateway

> Part of the [Crypto Exchange Root Architecture](../README.md).

The **API Gateway** serves as ingress for the cryptocurrency exchange platform. Built with **Spring Cloud Gateway** on top of **Project Reactor** and **Netty**, it provides high-throughput, non-blocking asynchronous request routing, WebSocket proxying, defense-in-depth perimeter security, distributed trace correlation, and standardized RFC 7807 error handling.

---

## Table of Contents

- [Features](#features)
- [Routing & Filter Pipeline](#routing--filter-pipeline)
  - [Route Table](#route-table)
  - [Reactive Filter Pipeline](#reactive-filter-pipeline)
- [Perimeter Security & Internal Endpoint Isolation](#perimeter-security--internal-endpoint-isolation)
  - [Identity Header Anti-Spoofing](#identity-header-anti-spoofing)
  - [Zero-Trust Internal Endpoint Blocking](#zero-trust-internal-endpoint-blocking)
- [Global Error Handling (RFC 7807)](#global-error-handling-rfc-7807)
- [Observability & Distributed Tracing](#observability--distributed-tracing)
- [Configuration](#configuration)
  - [Environment Variables](#environment-variables)
  - [HTTP Client Timeouts](#http-client-timeouts)
- [Main Classes](#main-classes)
  - [Error Handling](#error-handling)
  - [Filters](#filters)
  - [Configuration](#configuration-1)
- [References](#references)

---

## Features

- **Programmatic Route Definitions**: Route mapping using Spring Cloud Gateway's `RouteLocatorBuilder` Java DSL.
- **Decoupled Path Rewriting**: Strips public API prefixes (`/api/v1/{service}/**`) before forwarding to downstream microservices.
- **WebSocket Protocol Upgrading**: Transparent bidirectional WebSocket proxying (`/ws`) to `market-data-service`.
- **Distributed Trace Correlation**: Ingress `TraceIdFilter` propagates client `X-Trace-Id` or generates UUIDv4, forwarding downstream and guaranteeing presence in client response headers.
- **Perimeter Identity Anti-Spoofing**: Unconditionally strips client-forged `X-User-Id` and `X-User-Role` headers at the ingress boundary to enforce Zero Trust.
- **Zero-Trust Internal API Isolation**: Reactive `WebFilter` blocking external access to internal endpoints (`/internal/**`, `/internal`) with HTTP 403 Forbidden and RFC 7807 `ApiErrorResponse`.
- **Hardened Security**: Case-insensitive path normalization and matrix-parameter (`/internal;...`) stripping to eliminate security filter bypass vectors.
- **Uniform RFC 7807 Error Contract**: Custom `GlobalErrorWebExceptionHandler` intercepts all gateway-originating errors (404, 500, 502, 503, 504), hiding internal Netty stack traces and rendering consistent `ApiErrorResponse` envelopes.
- **Observability Stack Integration**: Exposes `/actuator/prometheus` and `/actuator/health` for Prometheus scraping (ADR 0009).
- **Resilience & Timeouts**: Configurable HTTP client connect (3000ms) and response (5000ms) timeouts preventing thread pool starvation.

---

## Routing & Filter Pipeline

Downstream microservices run inside an isolated internal Docker bridge network (`crypto-network`) and expose canonical REST endpoints (e.g. `POST /login`, `POST /orders`, `GET /balances`). The API Gateway handles path prefix matching and URL rewriting:

```mermaid
flowchart TD
    Client["Client / External Consumer"] -->|HTTP / WebSocket| TraceFilter["1. TraceIdFilter (HIGHEST)"]
    TraceFilter -->|Set X-Trace-Id| SanitizeFilter["2. HeaderSanitizationFilter (HIGHEST + 1)"]
    SanitizeFilter -->|Strip X-User-Id / Role| BlockFilter["3. InternalEndpointBlockFilter (HIGHEST + 2)"]
    
    BlockFilter -.->|Block /internal/**| Renderer["ErrorResponseRenderer"]
    Renderer -.->|RFC 7807 403 Forbidden| Client
    
    BlockFilter -->|Valid Request| Router["RouteLocator (Java DSL)"]
    
    subgraph Network ["Downstream Microservices (crypto-network)"]
        Auth["auth-service (:8081)"]
        Trading["trading-service (:8082)"]
        Wallet["wallet-service (:8083)"]
        MarketREST["market-data-service (:8084)"]
        MarketWS["market-data-service (:8084)"]
    end
    
    Router -->|HTTP Forward| Auth
    Router -->|HTTP Forward| Trading
    Router -->|HTTP Forward| Wallet
    Router -->|HTTP Forward| MarketREST
    Router -->|WebSocket Proxy| MarketWS
    
    Router -.->|404 / 502 / 503 / 504| GlobalHandler["GlobalErrorWebExceptionHandler (Order: -2)"]
    GlobalHandler -.->|Standardized Error| Renderer
```

### Route Table

| Route ID | Ingress Path | Rewrite Target | Downstream Target (Default) | Protocol |
| :--- | :--- | :--- | :--- | :--- |
| `auth-service-route` | `/api/v1/auth/**` | `/${segment}` | `http://auth-service:8081` | HTTP REST |
| `trading-service-route` | `/api/v1/trading/**` | `/${segment}` | `http://trading-service:8082` | HTTP REST |
| `wallet-service-route` | `/api/v1/wallet/**` | `/${segment}` | `http://wallet-service:8083` | HTTP REST |
| `market-data-service-route` | `/api/v1/market/**` | `/${segment}` | `http://market-data-service:8084` | HTTP REST |
| `market-data-ws-route` | `/ws` | N/A (direct proxy) | `ws://market-data-service:8084` | WebSocket |

> **Note**: Both `/api/v1/{service}` (no trailing slash) and `/api/v1/{service}/{subpath}` are correctly rewritten to `/` and `/{subpath}` respectively.

---

## Perimeter Security & Internal Endpoint Isolation

### Identity Header Anti-Spoofing

Downstream microservices rely on `X-User-Id` and `X-User-Role` passed by the Gateway for authenticated actions. `HeaderSanitizationFilter` executes at `Ordered.HIGHEST_PRECEDENCE + 1` to strip any incoming client-supplied identity headers before routing, preventing privilege escalation.

### Zero-Trust Internal Endpoint Blocking

Internal microservices expose sensitive management and synchronous inter-service communication endpoints (such as pre-trade balance holds: `POST /internal/v1/wallets/reserve`). These must never be exposed to public ingress.

The Gateway implements a two-tier defense:
1. **Zero Route Mapping**: No public route is mapped to `/internal/**`.
2. **`InternalEndpointBlockFilter`**: Registered with `Ordered.HIGHEST_PRECEDENCE + 2`. It intercepts requests before route matching or handler mapping:
   - Sanitizes URI paths: converts to lowercase and strips matrix parameters (e.g., `/internal;jsessionid=...`).
   - Evaluates prefix (`/internal/`), equality (`/internal`), sub-segment (`.../internal/...`), and service-prefixed root (`/api/v1/{service}/internal`).
   - Immediately terminates the request and returns an RFC 7807 problem details response via `ErrorResponseRenderer`.

---

## Global Error Handling (RFC 7807)

`GlobalErrorWebExceptionHandler` registers at `@Order(-2)` to override Spring Boot's default error handler. All Gateway errors adhere to `ApiErrorResponse`:

```json
{
  "status": 404,
  "code": "RESOURCE_NOT_FOUND",
  "message": "Requested route or resource not found",
  "timestamp": 1727254500000,
  "path": "/api/v1/unknown",
  "traceId": "c8a14b9812345678abcdef0123456789",
  "errors": []
}
```

Mapping rules:
- `404 Not Found` $\rightarrow$ `ErrorCode.RESOURCE_NOT_FOUND`
- `405 Method Not Allowed` $\rightarrow$ `ErrorCode.METHOD_NOT_ALLOWED`
- `502 / 503 Service Unavailable / Connection Refused` $\rightarrow$ `ErrorCode.SERVICE_UNAVAILABLE`
- `504 Gateway Timeout` $\rightarrow$ `ErrorCode.SERVICE_UNAVAILABLE`
- `500 Internal Server Error` $\rightarrow$ `ErrorCode.INTERNAL_SERVER_ERROR`

---

## Observability & Distributed Tracing

- **Correlation Tracing**: `TraceIdFilter` validates incoming `X-Trace-Id` or generates a 32-character hex traceId (UUID without hyphens, conforming to OpenTelemetry / W3C standards). Propagates to downstream request headers and client response headers.
- **Metrics Scraping**: Exposes `/actuator/prometheus` using `micrometer-registry-prometheus` for Prometheus scraping configured in ADR 0009.
- **Health Checks**: Exposes `/actuator/health` with `UP` status for container orchestrators and load balancers.

---

## Configuration

Configuration is managed via `application.yml` and bound to `GatewayRoutesProperties`.

### Environment Variables

| Variable | Description | Default Value |
| :--- | :--- | :--- |
| `PORT` / `server.port` | HTTP server port | `8080` |
| `AUTH_SERVICE_URL` | Target URI for auth service | `http://auth-service:8081` |
| `TRADING_SERVICE_URL` | Target URI for trading service | `http://trading-service:8082` |
| `WALLET_SERVICE_URL` | Target URI for wallet service | `http://wallet-service:8083` |
| `MARKET_DATA_SERVICE_URL` | Target URI for market data REST service | `http://market-data-service:8084` |
| `MARKET_DATA_WS_URL` | Target URI for market data WebSocket stream | `ws://market-data-service:8084` |

### HTTP Client Timeouts

Configured in `application.yml` under `spring.cloud.gateway.httpclient`:
- **Connect Timeout**: `3000ms`
- **Response Timeout**: `5s`

---

## Main Classes

### Error Handling
- **`ErrorResponseRenderer`**: Deep module encapsulating Netty `DataBuffer` management, Jackson serialization, and RFC 7807 `ApiErrorResponse` writing.
- **`GlobalErrorWebExceptionHandler`**: Reactive exception handler mapping Gateway status codes and exceptions to standardized domain error codes.

### Filters
- **`TraceIdFilter`**: Extracts or generates `X-Trace-Id` for end-to-end request tracing (`HIGHEST_PRECEDENCE`).
- **`HeaderSanitizationFilter`**: Anti-spoofing perimeter filter stripping `X-User-Id` and `X-User-Role` (`HIGHEST_PRECEDENCE + 1`).
- **`InternalEndpointBlockFilter`**: Defense-in-depth filter blocking `/internal/**` endpoints with 403 Forbidden (`HIGHEST_PRECEDENCE + 2`).

### Configuration
- **`GatewayRouteConfiguration`**: Defines Gateway routes using `RouteLocatorBuilder` Java DSL.
- **`GatewayRoutesProperties`**: Strongly-typed configuration properties binding downstream service URLs.

---

## References

- [Crypto Exchange Root README](../README.md)
- [ADR 0005: Common Module Contracts and Event Schemas](../docs/adr/0005-common-module-contracts-and-event-schemas.md)
- [ADR 0007: Gateway Route Configuration and Internal API Isolation](../docs/adr/0007-gateway-route-configuration-and-internal-isolation.md)
- [ADR 0009: Observability Stack Infrastructure](../docs/adr/0009-observability-stack.md)
- [Spring Cloud Gateway Documentation](https://docs.spring.io/spring-cloud-gateway/reference/)
