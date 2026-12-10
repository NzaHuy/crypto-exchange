package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRouteIT {

    private static WireMockServer wireMockServer;
    private static KeyPair testKeyPair;
    private static GenericContainer<?> redisContainer;

    @LocalServerPort private int port;

    @Autowired private RouteLocator routeLocator;

    private WebTestClient webTestClient;

    @BeforeAll
    static void startServers() throws Exception {
        wireMockServer = new WireMockServer(wireMockConfig().dynamicPort());
        wireMockServer.start();

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        testKeyPair = kpg.generateKeyPair();
    }

    @AfterAll
    static void stopServers() {
        if (wireMockServer != null) {
            wireMockServer.stop();
        }
        if (redisContainer != null) {
            redisContainer.stop();
        }
    }

    private static boolean isPortReachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("gateway.routes.auth-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.trading-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.wallet-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.market-data-service-url", () -> wireMockServer.baseUrl());
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");

        if (isPortReachable(6379)) {
            registry.add("spring.data.redis.host", () -> "localhost");
            registry.add("spring.data.redis.port", () -> 6379);
            registry.add("spring.data.redis.timeout", () -> "2000ms");
        } else {
            GenericContainer<?> redis =
                    new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
                            .withExposedPorts(6379);
            redis.start();
            redisContainer = redis;
            registry.add("spring.data.redis.host", redis::getHost);
            registry.add("spring.data.redis.port", redis::getFirstMappedPort);
            registry.add("spring.data.redis.timeout", () -> "2000ms");
        }
    }

    private String createValidToken() {
        return TestJwtUtils.createToken(
                testKeyPair.getPrivate(),
                "test-user-id",
                "ROLE_USER",
                "crypto-exchange",
                Instant.now().plusSeconds(900));
    }

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();
        webTestClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    @DisplayName("Should rewrite /api/v1/auth/** and forward to auth-service")
    void authRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                post(urlEqualTo("/login"))
                        .willReturn(
                                okJson("{\"token\":\"jwt-test-token\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"user@example.com\",\"password\":\"Secret123\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.token")
                .isEqualTo("jwt-test-token");

        wireMockServer.verify(postRequestedFor(urlEqualTo("/login")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/trading/** and forward to trading-service")
    void tradingRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                post(urlEqualTo("/orders"))
                        .willReturn(
                                okJson("{\"orderId\":\"order-123\",\"status\":\"NEW\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .post()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"symbol\":\"BTC_USDT\",\"side\":\"BUY\",\"quantity\":1}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.orderId")
                .isEqualTo("order-123");

        wireMockServer.verify(postRequestedFor(urlEqualTo("/orders")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/trading/pairs and forward to trading-service")
    void tradingPairsRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/pairs"))
                        .willReturn(
                                okJson("{\"data\":[{\"symbol\":\"BTC_USDT\"}]}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/trading/pairs")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[0].symbol")
                .isEqualTo("BTC_USDT");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/pairs")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/trading/pairs/{symbol} and forward to trading-service")
    void tradingPairSingleRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/pairs/BTC_USDT"))
                        .willReturn(
                                okJson(
                                                "{\"data\":{\"symbol\":\"BTC_USDT\",\"status\":\"TRADING\"}}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/trading/pairs/BTC_USDT")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.symbol")
                .isEqualTo("BTC_USDT")
                .jsonPath("$.data.status")
                .isEqualTo("TRADING");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/pairs/BTC_USDT")));
    }

    @Test
    @DisplayName(
            "Should rewrite unnormalized symbol path /api/v1/trading/pairs/btc-usdt and forward to trading-service")
    void tradingPairSingleRoute_shouldRewriteUnnormalizedSymbolPathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/pairs/btc-usdt"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"data\":{\"symbol\":\"BTC_USDT\",\"status\":\"TRADING\"}}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/trading/pairs/btc-usdt")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data.symbol")
                .isEqualTo("BTC_USDT")
                .jsonPath("$.data.status")
                .isEqualTo("TRADING");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/pairs/btc-usdt")));
    }

    @Test
    @DisplayName(
            "Should forward 404 RFC 7807 problem details when pair not found on trading-service")
    void tradingPairSingleRoute_shouldForward404WhenNotFound() {
        wireMockServer.stubFor(
                get(urlEqualTo("/pairs/UNKNOWN_PAIR"))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                """
                                                {
                                                  "status": 404,
                                                  "code": "TRADING_PAIR_NOT_FOUND",
                                                  "message": "Trading pair not found: UNKNOWN_PAIR",
                                                  "path": "/pairs/UNKNOWN_PAIR",
                                                  "traceId": "mock-trace-404",
                                                  "timestamp": 1700000000000,
                                                  "errors": []
                                                }
                                                """)));

        webTestClient
                .get()
                .uri("/api/v1/trading/pairs/UNKNOWN_PAIR")
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(404)
                .jsonPath("$.code")
                .isEqualTo("TRADING_PAIR_NOT_FOUND")
                .jsonPath("$.message")
                .isEqualTo("Trading pair not found: UNKNOWN_PAIR");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/pairs/UNKNOWN_PAIR")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/wallet/** and forward to wallet-service")
    void walletRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/balances"))
                        .willReturn(
                                okJson("{\"data\":[{\"asset\":\"USDT\",\"available\":\"1000\"}]}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[0].asset")
                .isEqualTo("USDT");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/balances")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/market/** and forward to market-data-service")
    void marketRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/ticker"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\",\"lastPrice\":\"65000.00\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/ticker")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.symbol")
                .isEqualTo("BTC_USDT");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/ticker")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/market/ticker/{symbol} and forward to market-data-service")
    void marketSingleTickerRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/ticker/BTC_USDT"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\",\"lastPrice\":\"65000.00\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/ticker/BTC_USDT")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.symbol")
                .isEqualTo("BTC_USDT");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/ticker/BTC_USDT")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/market/trades/{symbol} and forward to market-data-service")
    void marketTradesRoute_shouldRewritePathAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/trades/BTC_USDT?limit=50"))
                        .willReturn(
                                okJson(
                                                "{\"data\":[{\"symbol\":\"BTC_USDT\",\"price\":\"65000.00\"}]}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/trades/BTC_USDT?limit=50")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[0].symbol")
                .isEqualTo("BTC_USDT");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/trades/BTC_USDT?limit=50")));
    }

    @Test
    @DisplayName("Should rewrite /api/v1/market without trailing slash to / and forward")
    void marketRoute_shouldRewritePathWithoutTrailingSlashAndForward() {
        wireMockServer.stubFor(
                get(urlEqualTo("/"))
                        .willReturn(
                                okJson("{\"status\":\"UP\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");

        wireMockServer.verify(getRequestedFor(urlEqualTo("/")));
    }

    @Test
    @DisplayName("Should preserve query parameters when routing through gateway")
    void queryParams_shouldBePreservedThroughGateway() {
        wireMockServer.stubFor(
                get(urlEqualTo("/klines?symbol=BTC_USDT&interval=1m"))
                        .willReturn(okJson("[]").withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/klines?symbol=BTC_USDT&interval=1m")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .isEqualTo("[]");

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/klines?symbol=BTC_USDT&interval=1m"))
                        .withQueryParam("symbol", equalTo("BTC_USDT"))
                        .withQueryParam("interval", equalTo("1m")));
    }

    @Test
    @DisplayName(
            "Should block direct /internal/** requests with 403 Forbidden and ApiErrorResponse")
    void internalPath_shouldBeBlockedAtGateway() {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/internal/v1/wallets/reserve")
                        .exchange()
                        .expectStatus()
                        .isForbidden()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("FORBIDDEN");
        assertThat(response.message())
                .isEqualTo("Access to internal endpoints is blocked at API Gateway");
        assertThat(response.path()).isEqualTo("/internal/v1/wallets/reserve");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should block path-traversal attempts to access /internal/ with 403 Forbidden")
    void internalPathTraversal_shouldBeBlockedAtGateway() {
        webTestClient
                .get()
                .uri("/api/v1/wallet/../internal/test")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .contentType(MediaType.APPLICATION_JSON);

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should block requests ending with /internal with 403 Forbidden")
    void internalPathSuffix_shouldBeBlockedAtGateway() {
        webTestClient
                .get()
                .uri("/api/v1/wallet/internal")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .contentType(MediaType.APPLICATION_JSON);

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should configure standardized routes for downstream microservices")
    void routes_shouldBeProperlyConfiguredInRouteLocator() {
        List<Route> routes = routeLocator.getRoutes().collectList().block();
        assertThat(routes).isNotNull();

        List<String> routeIds = routes.stream().map(Route::getId).toList();
        assertThat(routeIds)
                .containsExactlyInAnyOrder(
                        "auth-login-route",
                        "auth-login-2fa-route",
                        "auth-2fa-disable-route",
                        "auth-register-route",
                        "auth-service-route",
                        "trading-order-placement-route",
                        "trading-public-route",
                        "trading-service-route",
                        "wallet-service-route",
                        "market-data-service-route");
    }

    @Test
    @DisplayName("Should propagate client X-Trace-Id downstream and in response headers")
    void shouldPropagateClientTraceIdDownstreamAndInResponse() {
        wireMockServer.stubFor(
                get(urlEqualTo("/ticker"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/ticker")
                .header(HeaderConstants.X_TRACE_ID, "custom-trace-id-12345")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HeaderConstants.X_TRACE_ID, "custom-trace-id-12345");

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/ticker"))
                        .withHeader(HeaderConstants.X_TRACE_ID, equalTo("custom-trace-id-12345")));
    }

    @Test
    @DisplayName("Should generate and return X-Trace-Id when omitted by client")
    void shouldGenerateAndReturnTraceIdWhenMissing() {
        wireMockServer.stubFor(
                get(urlEqualTo("/ticker"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\"}")
                                        .withHeader("Content-Type", "application/json")));

        String responseTraceId =
                webTestClient
                        .get()
                        .uri("/api/v1/market/ticker")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .exists(HeaderConstants.X_TRACE_ID)
                        .returnResult(String.class)
                        .getResponseHeaders()
                        .getFirst(HeaderConstants.X_TRACE_ID);

        assertThat(responseTraceId).isNotBlank();
        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/ticker"))
                        .withHeader(HeaderConstants.X_TRACE_ID, equalTo(responseTraceId)));
    }

    @Test
    @DisplayName("Should strip spoofed X-User-Id and X-User-Role headers before forwarding")
    void shouldStripSpoofedIdentityHeadersBeforeForwarding() {
        wireMockServer.stubFor(
                get(urlEqualTo("/ticker"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\"}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/ticker")
                .header(HeaderConstants.X_USER_ID, "spoofed-user-id")
                .header(HeaderConstants.X_USER_ROLE, "ADMIN")
                .exchange()
                .expectStatus()
                .isOk();

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/ticker"))
                        .withoutHeader(HeaderConstants.X_USER_ID)
                        .withoutHeader(HeaderConstants.X_USER_ROLE));
    }

    @Test
    @DisplayName("Should return RFC 7807 ApiErrorResponse when accessing unknown route (404)")
    void shouldHandleUnknownRouteWithUniformApiErrorResponse() {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/non-existent-route")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                        .exchange()
                        .expectStatus()
                        .isNotFound()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(404);
        assertThat(response.code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(response.path()).isEqualTo("/api/v1/non-existent-route");
        assertThat(response.traceId()).isNotBlank();
    }

    @Test
    @DisplayName("Should expose Actuator health and Prometheus metrics endpoints")
    void shouldExposeActuatorEndpointsForObservability() {
        webTestClient
                .get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");

        webTestClient.get().uri("/actuator/prometheus").exchange().expectStatus().isOk();
    }
}
