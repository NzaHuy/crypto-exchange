# API Gateway

Single ingress for the cryptocurrency exchange platform, built with Spring Cloud Gateway and Spring WebFlux. It routes external HTTP traffic to downstream microservices, terminates and manages WebSocket streaming connections, propagates distributed trace IDs, sanitizes identity and proxy headers, and enforces zero-trust perimeter security by blocking public access to internal endpoints.

## Architecture & Request Flow

```mermaid
flowchart TD
    Client["Client (Browser / Mobile / Bot)"] --> TraceFilter["1. TraceIdFilter (HIGHEST_PRECEDENCE)"]
    TraceFilter --> SanitizeFilter["2. HeaderSanitizationFilter (HIGHEST + 1)"]
    SanitizeFilter --> BlockFilter["3. InternalEndpointBlockFilter (HIGHEST + 2)"]

    BlockFilter -.->|"Blocked: /internal/** or bypass attempt"| ErrorRenderer["ErrorResponseRenderer (403 Forbidden)"]
    ErrorRenderer -.-> Client

    BlockFilter --> WsCheck{"Path is /ws ?"}
    
    WsCheck -->|"Yes: SimpleUrlHandlerMapping - Order -1"| WsHandler["GatewayWebSocketHandler"]
    WsHandler --> JsonRpc["JsonRpcProtocolHandler"]
    JsonRpc --> WsAuth["WebSocketTokenValidator (RS256 JWT)"]
    JsonRpc --> WsRate["WebSocketRateLimiter (Sliding Window 5 msg/s)"]
    JsonRpc --> WsRegistry["WebSocketSubscriptionRegistry"]

    WsCheck -->|"No: RouteLocator - Java DSL"| Router["Spring Cloud Gateway Router"]

    subgraph Downstream ["Internal Microservice Network"]
        Auth["auth-service (:8081)"]
        Trading["trading-service (:8082)"]
        Wallet["wallet-service (:8083)"]
        Market["market-data-service (:8084)"]
    end

    Router -->|"/api/v1/auth/**"| Auth
    Router -->|"/api/v1/trading/**"| Trading
    Router -->|"/api/v1/wallet/**"| Wallet
    Router -->|"/api/v1/market/**"| Market

    Router -.->|"4xx / 5xx Error"| GlobalHandler["GlobalErrorWebExceptionHandler (Order -2)"]
    GlobalHandler -.-> ErrorRenderer
```

---

## Routing Architecture

### REST Microservices

Routes are configured programmatically in `GatewayRouteConfiguration` using Spring Cloud Gateway's Java DSL (`RouteLocatorBuilder`). Downstream routing decouples external URI prefixes from internal controller endpoints.

| Route ID | Ingress Path | Rewritten Downstream Path | Target Service | Protocol |
| :--- | :--- | :--- | :--- | :--- |
| `auth-service-route` | `/api/v1/auth/**` | `/${segment}` (or `/`) | `http://auth-service:8081` | HTTP/REST |
| `trading-service-route` | `/api/v1/trading/**` | `/${segment}` (or `/`) | `http://trading-service:8082` | HTTP/REST |
| `wallet-service-route` | `/api/v1/wallet/**` | `/${segment}` (or `/`) | `http://wallet-service:8083` | HTTP/REST |
| `market-data-service-route` | `/api/v1/market/**` | `/${segment}` (or `/`) | `http://market-data-service:8084` | HTTP/REST |

Both `/api/v1/{service}` and `/api/v1/{service}/{subpath}` rewrite to `/` and `/{subpath}` respectively.

### WebSocket Ingress

WebSocket connections connect directly to `/ws` and are handled in-process by `GatewayWebSocketConfiguration` (`SimpleUrlHandlerMapping` with `@Order(-1)`), taking precedence over route predicates. The Gateway acts as a stateful WebSocket connection termination layer, managing pub/sub topic routing, client authentication, and rate limiting.

---

## Perimeter Security & Filter Pipeline

Requests pass through a chain of three reactive `WebFilter` components before routing or WebSocket handling:

```
[Request] -> TraceIdFilter (Order: Integer.MIN_VALUE)
          -> HeaderSanitizationFilter (Order: Integer.MIN_VALUE + 1)
          -> InternalEndpointBlockFilter (Order: Integer.MIN_VALUE + 2)
          -> Route Matching / WebSocket Handler
```

### 1. `TraceIdFilter` (`HIGHEST_PRECEDENCE`)
- Extracts distributed trace identifiers from incoming `X-Trace-Id` headers.
- Enforces strict validation: `^[a-zA-Z0-9_-]{1,64}$`.
- If missing or invalid, generates a new cryptographically secure 32-character hexadecimal UUID.
- Propagates `X-Trace-Id` both downstream to microservices and back to the client in the response headers.

### 2. `HeaderSanitizationFilter` (`HIGHEST_PRECEDENCE + 1`)
Enforces perimeter zero-trust by stripping sensitive identity and reverse-proxy routing override headers before requests can reach downstream microservices:
- **Client Identity Headers**: Strips `X-User-Id` and `X-User-Role` to prevent callers from spoofing authenticated user identities. Downstream services must only trust identity injected by internal gateway filters.
- **Routing Override Headers**: Strips `X-Original-URL`, `X-Rewrite-URL`, and client-supplied `X-Forwarded-Prefix` to prevent path-spoofing and upstream proxy routing confusion attacks.

### 3. `InternalEndpointBlockFilter` (`HIGHEST_PRECEDENCE + 2`)
Guards private `/internal/**` microservice endpoints from public ingress with multi-layered defense-in-depth:
- **Authority Validation**: Rejects requests where the URI authority or host targets `internal`.
- **Poison Byte & Null Character Check**: Rejects `%00` and `\0` null-byte poison sequences.
- **Recursive URL Decoding**: Recursively decodes paths up to 3 passes (e.g. `%252f` -> `%2f` -> `/`) to neutralize double and triple URL encoding evasion techniques.
- **Path Canonicalization**:
  - Strips URI matrix parameters (`;...`) at any path segment.
  - Collapses consecutive slashes (`//`, `///`) to a single `/`.
  - Resolves dot-segments (`/./` and `/../`) to protect against directory traversal.
- **Segment Matching**:
  - Blocks direct access: `/internal` or `/internal/**`.
  - Blocks rewritten prefix paths: `/api/v1/{service}/internal` or `/api/v1/{service}/internal/**`.
  - Allows valid public sub-resources (e.g., `/api/v1/wallet/transfers/internal` is recognized as a transfer type, not an internal API).
- **Error Response**: Immediately terminates blocked requests with HTTP `403 Forbidden` (`FORBIDDEN`) formatted as RFC 7807 JSON.

---

## WebSocket JSON-RPC 2.0 Protocol Specification

The `/ws` endpoint implements the [JSON-RPC 2.0 specification](https://www.jsonrpc.org/specification) for client-server bidirectional communication.

### Supported RPC Methods

#### 1. `PING` / `PONG` (Keep-Alive)
- **Request**: `{"jsonrpc": "2.0", "id": 1, "method": "PING"}`
- **Response**: `{"jsonrpc": "2.0", "id": 1, "result": "PONG"}`
- Clients may also send `{"jsonrpc": "2.0", "method": "PONG"}` as a notification; the server logs this heartbeat without emitting a response.

#### 2. `AUTH` (Session Authentication)
- Authenticates a WebSocket session using an RS256-signed JWT token.
- **Request**: `{"jsonrpc": "2.0", "id": 2, "method": "AUTH", "params": ["<jwt_access_token>"]}`
- **Response**: `{"jsonrpc": "2.0", "id": 2, "result": {"authenticated": true, "userId": "usr_12345"}}`
- **Validation Rules**:
  - Enforces RS256 cryptographic signature against configured public key.
  - Enforces token claim `typ == "ACCESS"`.
  - Enforces `issuer` matches expected issuer.
  - Enforces expiration time (`exp`).
  - Extracts subject (`sub`) as `userId`.

#### 3. `SUBSCRIBE` (Topic Subscription)
- Subscribes the current session to one or more market data streams.
- **Format**: `{symbol}@{streamType}` (e.g., `btcusdt@trade`, `ethusdt@depth`).
- **Request**: `{"jsonrpc": "2.0", "id": 3, "method": "SUBSCRIBE", "params": ["btcusdt@trade", "ethusdt@depth"]}`
- **Response**: `{"jsonrpc": "2.0", "id": 3, "result": null}`
- **Private Streams**: Subscribing to private streams (e.g. `order`, `balance`) requires prior successful `AUTH`. Returns `UNAUTHORIZED` (-32001) if unauthenticated.
- **Limits**: Maximum 50 active subscriptions per session.

#### 4. `UNSUBSCRIBE`
- Unsubscribes from active streams.
- **Request**: `{"jsonrpc": "2.0", "id": 4, "method": "UNSUBSCRIBE", "params": ["btcusdt@trade"]}`
- **Response**: `{"jsonrpc": "2.0", "id": 4, "result": null}`

#### 5. `LIST_SUBSCRIPTIONS`
- Lists all active stream subscriptions for the current session.
- **Request**: `{"jsonrpc": "2.0", "id": 5, "method": "LIST_SUBSCRIPTIONS"}`
- **Response**: `{"jsonrpc": "2.0", "id": 5, "result": ["btcusdt@trade"]}`

### Market Data Stream Broadcast

`WebSocketBroadcastConsumer` subscribes to Kafka topics `trading.trades` and `marketdata.ticks` using a separate `gateway-broadcast-<instance-id>` consumer group for each Gateway instance, maps trade, ticker, candle, and depth events to public payloads, and fans out messages to matching WebSocket subscribers in the `{stream, data}` wrapper. Trade payloads omit internal user IDs, order IDs, and fee breakdowns.

```json
{
  "stream": "btcusdt@trade",
  "data": {
    "e": "trade",
    "E": 1727254500000,
    "s": "BTCUSDT",
    "t": 8899,
    "p": "67500.50",
    "q": "0.125",
    "T": 1727254500000,
    "m": true,
    "M": true
  }
}
```

Ticker updates on `btcusdt@ticker` wrap a `24hrTicker` payload containing `e`, `E`, `s`, `c`, `o`, `p`, `P`, `h`, `l`, `v`, and `q`.

Kline updates on `btcusdt@kline_1m` carry candle times and OHLCV in `data.k`. The boolean `data.k.x` is `false` while the candle is forming and `true` when it closes. Live updates are available for the intervals configured in `marketdata.binance.streams`, which defaults to `1m`, `5m`, `15m`, `1h`, `4h`, and `1d`.

Depth updates on `btcusdt@depth20` carry a reference order book snapshot with `lastUpdateId`, `bids`, and `asks`. Each side has up to 20 levels expressed as `[price, quantity]` string pairs.

Set `GATEWAY_BROADCAST_INSTANCE_ID` to a unique, stable ID per replica to reuse its consumer offsets on restart. Gateway instances with the same Kafka group split partitions, so their local WebSocket subscribers only see a subset of updates.

Both streams also accept the canonical symbol form, for example `btc_usdt@kline_1m` and `btc_usdt@depth20`.

---

## Rate Limiting Architecture

The platform employs a multi-tiered rate limiting strategy:

```mermaid
flowchart LR
    subgraph Ingress ["API Gateway Perimeter"]
        direction TB
        WS["WebSocket Ingress (/ws)"] --> WsLimit["In-Memory Sliding Window<br/>(5 control msgs/sec per session)"]
        REST["REST Ingress (/api/v1/**)"] --> RestLimit["Distributed Token Bucket<br/>(Redis + Lua Scripts)"]
    end
    
    RestLimit --> IpLimit["IP-based Rate Limiter<br/>(DDoS & Public Route Protection)"]
    RestLimit --> UserLimit["User-based Tiered Limiter<br/>(Authenticated Financial Operations)"]
```

1. **WebSocket Control Frame Limiting**:
   - Implemented via `DefaultWebSocketRateLimiter` using a concurrent thread-safe sliding window algorithm.
   - Throttles control requests exceeding 5 messages per second per session (configurable via `gateway.websocket.max-control-messages-per-second`).
   - Responds with JSON-RPC error code `-32000` (`Rate limit exceeded`).
2. **REST Ingress Rate Limiting**:
   - Distributed Token Bucket rate limiting via Redis and atomic Lua scripts:
     - **IP-based Limiter**: Protects public endpoints and authentication routes against DDoS, credential stuffing, and unauthenticated brute-force attacks.
     - **User-based Tiered Limiter**: Enforces tiered throughput quotas for authenticated financial operations (e.g. order placement vs. reading market tickers).

---

## Error Handling & RFC 7807 Specification

All HTTP errors and gateway exceptions are captured by `GlobalErrorWebExceptionHandler` (`@Order(-2)`) and serialized as standard RFC 7807 `ApiErrorResponse` JSON.

```json
{
  "status": 403,
  "code": "FORBIDDEN",
  "message": "Access to internal endpoints is blocked at API Gateway",
  "timestamp": 1727254500000,
  "path": "/api/v1/wallet/internal/reserve",
  "traceId": "c8a14b9812345678abcdef0123456789",
  "errors": []
}
```

### Exception & Status Code Mapping

| HTTP Status / Exception | Domain ErrorCode | Description |
| :--- | :--- | :--- |
| `400 Bad Request` | `BAD_REQUEST` | Malformed request or invalid parameters |
| `401 Unauthorized` | `UNAUTHORIZED` | Missing or invalid authentication token |
| `403 Forbidden` | `FORBIDDEN` | Blocked path (e.g. `/internal/**`), path traversal, CORS violation |
| `404 Not Found` | `RESOURCE_NOT_FOUND` | Unknown route or non-existent path |
| `405 Method Not Allowed` | `METHOD_NOT_ALLOWED` | Unsupported HTTP method |
| `429 Too Many Requests` | `RATE_LIMIT_EXCEEDED` | Request rate limit exceeded |
| `503 Service Unavailable` / `ConnectException` | `SERVICE_UNAVAILABLE` | Downstream microservice down or connection refused |
| `504 Gateway Timeout` / `TimeoutException`| `SERVICE_UNAVAILABLE` | Downstream service response timed out |
| Other `500` / Unhandled | `INTERNAL_SERVER_ERROR` | Unexpected internal gateway error |

### JSON-RPC Error Codes (WebSocket)

| Code | Message | Description |
| :--- | :--- | :--- |
| `-32700` | `Parse error` | Invalid JSON received by the server |
| `-32600` | `Invalid Request` | JSON payload is not a valid JSON-RPC 2.0 object |
| `-32601` | `Method not found` | Method is unrecognized or not supported |
| `-32602` | `Invalid params` | Invalid method arguments or stream format |
| `-32603` | `Internal error` | Internal JSON-RPC processing error |
| `-32000` | `Rate limit exceeded` | Exceeded 5 control messages per second |
| `-32001` | `Unauthorized` | Session unauthenticated for requested private resource |

---

## Configuration Properties

Configuration is defined in `application.yml` and bound to typed Java records.

### Route & Upstream Properties (`GatewayRoutesProperties`)

| Property | Default Value | Description |
| :--- | :--- | :--- |
| `gateway.routes.auth-service-url` | `http://auth-service:8081` | Authentication microservice URI |
| `gateway.routes.trading-service-url` | `http://trading-service:8082` | Order execution and matching engine URI |
| `gateway.routes.wallet-service-url` | `http://wallet-service:8083` | Ledger and wallet microservice URI |
| `gateway.routes.market-data-service-url` | `http://market-data-service:8084` | Market data REST URI |

### WebSocket, Kafka Broadcast & Security Properties (`GatewayWebSocketProperties` & `GatewayJwtProperties`)

| Property | Default Value | Description |
| :--- | :--- | :--- |
| `gateway.websocket.max-subscriptions-per-connection` | `50` | Maximum active subscriptions per client connection |
| `gateway.websocket.buffer-capacity` | `512` | Per-session outbound reactive buffer capacity |
| `gateway.websocket.max-control-messages-per-second` | `5` | Maximum sliding-window control messages / sec |
| `spring.kafka.bootstrap-servers` | `localhost:9092` | Kafka broker bootstrap servers (`SPRING_KAFKA_BOOTSTRAP_SERVERS`) |
| `spring.kafka.consumer.group-id` | `gateway-broadcast-<instance-id>` | Each replica uses its own group for public broadcasts. The instance ID defaults to a random UUID and can be set with `GATEWAY_BROADCAST_INSTANCE_ID`. |
| `spring.kafka.listener.observation-enabled` | `true` | Propagates W3C `traceparent` observation context on Kafka consumption |
| `jwt.public-key` | *Embedded Public Key* | RS256 public key (PEM) for validating JWT signatures |
| `jwt.issuer` | `crypto-exchange` | Expected JWT issuer claim |

### HTTP Client Timeouts

Configured in `application.yml` under `spring.cloud.gateway.httpclient`:
- **Connect Timeout**: `3000ms`
- **Response Timeout**: `5s`

### Observability Endpoints

Spring Boot Actuator endpoints are exposed for platform health and metrics monitoring:
- `/actuator/health` — Application health check and dependency status
- `/actuator/prometheus` — Prometheus metrics scraping endpoint
- `/actuator/info` — Application build and git metadata

### Interactive API Documentation (Scalar UI & OpenAPI Proxy)

API documentation is **disabled by default** (`API_DOCS_ENABLED=false`) so production deployments fail closed with zero registered UI controllers, proxy routes, or allowlist entries.

When running locally with `API_DOCS_ENABLED=true`:
- **Scalar UI**: `GET /docs` (self-hosted `scalar.js` at `GET /docs/scalar.js`, `GET /docs/` redirects to `/docs`), configured offline-first (`with-default-fonts: false`, `telemetry: false`, `persist-auth: true`).
- **Exact-match `GET`-only OpenAPI spec proxy routes** (bypassing JWT verification and `userRateLimiterFilter`, stripping `Authorization` and `Cookie` headers):
  - `GET /v3/api-docs/auth` -> `${AUTH_SERVICE_URL}/v3/api-docs/external`
  - `GET /v3/api-docs/trading` -> `${TRADING_SERVICE_URL}/v3/api-docs/external`
  - `GET /v3/api-docs/wallet` -> `${WALLET_SERVICE_URL}/v3/api-docs/external`
  - `GET /v3/api-docs/market-data` -> `${MARKET_DATA_SERVICE_URL}/v3/api-docs/external`

---

## Development & Verification

### Running Locally

```bash
# Start API Gateway on port 8080 (set API_DOCS_ENABLED=true to enable Scalar UI at /docs)
API_DOCS_ENABLED=true ./gradlew :api-gateway:bootRun
```

### Running Tests & Code Quality Verification

```bash
# Execute unit tests
./gradlew :api-gateway:test

# Execute integration tests (WireMock & WebTestClient)
./gradlew :api-gateway:integrationTest

# Generate JaCoCo coverage report
./gradlew :api-gateway:jacocoTestReport

# Run static analysis and formatting checks
./gradlew :api-gateway:checkstyleMain :api-gateway:checkstyleTest :api-gateway:checkstyleIntegrationTest :api-gateway:spotbugsMain :api-gateway:spotlessCheck
```
