# API Gateway

Single ingress for the cryptocurrency exchange platform, built with Spring Cloud Gateway. It routes external HTTP and WebSocket traffic to downstream microservices, propagates distributed trace IDs, sanitizes identity headers, and blocks public access to internal endpoints.

## Architecture & Request Flow

```mermaid
flowchart TD
    Client["Client"] --> TraceFilter["1. TraceIdFilter (HIGHEST)"]
    TraceFilter --> SanitizeFilter["2. HeaderSanitizationFilter (HIGHEST + 1)"]
    SanitizeFilter --> BlockFilter["3. InternalEndpointBlockFilter (HIGHEST + 2)"]

    BlockFilter -.->|Blocked: /internal/**| ErrorRenderer["ErrorResponseRenderer (403 Forbidden)"]
    ErrorRenderer -.-> Client

    BlockFilter --> Router["RouteLocator (Java DSL)"]

    subgraph Downstream ["Internal Network"]
        Auth["auth-service (:8081)"]
        Trading["trading-service (:8082)"]
        Wallet["wallet-service (:8083)"]
        Market["market-data-service (:8084)"]
    end

    Router -->|/api/v1/auth/**| Auth
    Router -->|/api/v1/trading/**| Trading
    Router -->|/api/v1/wallet/**| Wallet
    Router -->|/api/v1/market/**| Market
    Router -->|/ws, /ws/**| Market

    Router -.->|4xx / 5xx Error| GlobalHandler["GlobalErrorWebExceptionHandler (Order -2)"]
    GlobalHandler -.-> ErrorRenderer
```

## Routing

Routes are configured programmatically in `GatewayRouteConfiguration` using Spring Cloud Gateway's Java DSL.

| Route ID | Ingress Path | Rewritten Path | Target Service | Protocol |
| :--- | :--- | :--- | :--- | :--- |
| `auth-service-route` | `/api/v1/auth/**` | `/${segment}` | `http://auth-service:8081` | HTTP |
| `trading-service-route` | `/api/v1/trading/**` | `/${segment}` | `http://trading-service:8082` | HTTP |
| `wallet-service-route` | `/api/v1/wallet/**` | `/${segment}` | `http://wallet-service:8083` | HTTP |
| `market-data-service-route` | `/api/v1/market/**` | `/${segment}` | `http://market-data-service:8084` | HTTP |
| `market-data-ws-route` | `/ws`, `/ws/**` | None (pass-through) | `ws://market-data-service:8084` | WebSocket |

Both `/api/v1/{service}` and `/api/v1/{service}/{subpath}` rewrite to `/` and `/{subpath}` respectively, keeping downstream controllers decoupled from Gateway route prefixes.

## Filters & Security

Requests pass through a chain of three reactive `WebFilter` components before route matching:

1. **`TraceIdFilter` (`HIGHEST_PRECEDENCE`)**: Reads `X-Trace-Id` from request headers (validates `^[a-zA-Z0-9_-]{1,64}$`) or generates a 32-character hex UUID. Sets `X-Trace-Id` on both the downstream request and client response.
2. **`HeaderSanitizationFilter` (`HIGHEST_PRECEDENCE + 1`)**: Strips client-supplied `X-User-Id` and `X-User-Role` headers to prevent identity spoofing against downstream microservices.
3. **`InternalEndpointBlockFilter` (`HIGHEST_PRECEDENCE + 2`)**: Rejects any request targeting internal APIs with `403 Forbidden` (`ErrorCode.FORBIDDEN`). Evaluates `/internal`, `/internal/...`, and `/api/v1/{service}/internal`, while stripping URI matrix parameters (`;...`) and normalizing case to prevent filter bypasses.

## Error Handling

Gateway-level errors (routing failures, timeouts, connection errors, or blocked endpoints) are handled by `GlobalErrorWebExceptionHandler` (`@Order(-2)`) and serialized via `ErrorResponseRenderer` as RFC 7807 `ApiErrorResponse` JSON:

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

### Exception & Status Code Mapping

| HTTP Status / Exception | Domain ErrorCode | Notes |
| :--- | :--- | :--- |
| `401 Unauthorized` | `UNAUTHORIZED` | Authentication required |
| `403 Forbidden` | `FORBIDDEN` | Blocked path (e.g. `/internal/**`) |
| `404 Not Found` | `RESOURCE_NOT_FOUND` | Unknown route or resource |
| `405 Method Not Allowed` | `METHOD_NOT_ALLOWED` | Unsupported HTTP method |
| `429 Too Many Requests` | `RATE_LIMIT_EXCEEDED` | Rate limit exceeded |
| `502 / 503` or `ConnectException` | `SERVICE_UNAVAILABLE` | Downstream service down or connection refused |
| `504` or `TimeoutException` | `SERVICE_UNAVAILABLE` | Downstream request timed out |
| Other `500` / Unhandled | `INTERNAL_SERVER_ERROR` | Unexpected gateway error |

## Configuration

Settings are defined in `application.yml` and bound to `GatewayRoutesProperties`.

### Environment Variables

| Variable | Property | Default Value | Description |
| :--- | :--- | :--- | :--- |
| `SERVER_PORT` | `server.port` | `8080` | Gateway HTTP port |
| `AUTH_SERVICE_URL` | `gateway.routes.auth-service-url` | `http://auth-service:8081` | Auth service URI |
| `TRADING_SERVICE_URL` | `gateway.routes.trading-service-url` | `http://trading-service:8082` | Trading service URI |
| `WALLET_SERVICE_URL` | `gateway.routes.wallet-service-url` | `http://wallet-service:8083` | Wallet service URI |
| `MARKET_DATA_SERVICE_URL` | `gateway.routes.market-data-service-url` | `http://market-data-service:8084` | Market data REST URI |
| `MARKET_DATA_WS_URL` | `gateway.routes.market-data-ws-url` | `ws://market-data-service:8084` | Market data WebSocket URI |

### HTTP Client Timeouts

Configured in `application.yml` under `spring.cloud.gateway.httpclient`:
- **Connect Timeout**: `3000ms`
- **Response Timeout**: `5s`

### Observability

Actuator endpoints exposed:
- `/actuator/health` — Service health
- `/actuator/prometheus` — Prometheus metrics export
- `/actuator/info` — Build / application metadata

## Development

```bash
# Run API Gateway locally
./gradlew :api-gateway:bootRun

# Run unit tests
./gradlew :api-gateway:test

# Run integration tests (WireMock)
./gradlew :api-gateway:integrationTest
```

## References
- [Root Architecture Overview](../README.md)
