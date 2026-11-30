package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.created;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Integration tests for Redis token bucket rate limiting on authenticated endpoints (Issue #50).
 * Verifies: - 10 orders/sec burst limit on POST /api/v1/trading/orders - User quota isolation (User
 * A throttled does not affect User B) - Rate limiting on general authenticated endpoints
 * (/api/v1/trading/**, /api/v1/wallet/**) - Separate Redis token buckets for orders vs general
 * account queries - RFC 7807 ApiErrorResponse with HTTP 429, RATE_LIMIT_EXCEEDED, and correlated
 * X-Trace-Id - Standard response headers: X-RateLimit-Limit, X-RateLimit-Remaining,
 * X-RateLimit-Reset - Public trading endpoint bypass (/api/v1/trading/pairs/**) without
 * authentication - CORS preflight OPTIONS bypass
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayAuthenticatedRateLimiterIT {

    private static WireMockServer wireMockServer;
    private static KeyPair testKeyPair;
    private static GenericContainer<?> redisContainer;

    @LocalServerPort private int port;

    @Autowired private ReactiveStringRedisTemplate redisTemplate;
    @Autowired private ObjectMapper objectMapper;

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

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("gateway.routes.auth-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.trading-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.wallet-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.market-data-service-url", () -> wireMockServer.baseUrl());
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");

        registry.add("gateway.rate-limit.enabled", () -> "true");
        registry.add("gateway.rate-limit.authenticated.orders.replenish-rate", () -> "10");
        registry.add("gateway.rate-limit.authenticated.orders.burst-capacity", () -> "10");
        registry.add("gateway.rate-limit.authenticated.general.replenish-rate", () -> "1");
        registry.add("gateway.rate-limit.authenticated.general.burst-capacity", () -> "5");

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

    private static boolean isPortReachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();
        webTestClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();

        // Flush rate limiting keys in Redis before each test
        redisTemplate.keys("rl:*").flatMap(redisTemplate::delete).collectList().block();

        // Warm up connection pool, route matching, and Redis Lua script cache
        stubPublicPairsSuccess();
        stubWalletBalanceSuccess();
        stubOrderCreationSuccess();
        wireMockServer.stubFor(
                get(urlEqualTo("/orders"))
                        .willReturn(okJson("[]").withHeader("Content-Type", "application/json")));

        String warmupToken = createValidToken("warmup-user");
        webTestClient.get().uri("/api/v1/trading/pairs/BTC_USDT").exchange().expectStatus().isOk();
        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + warmupToken)
                .exchange();
        webTestClient
                .get()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + warmupToken)
                .exchange();

        // Clear warmup rate limit keys in Redis
        redisTemplate.keys("rl:*").flatMap(redisTemplate::delete).collectList().block();
    }

    private String createValidToken(String userId) {
        return TestJwtUtils.createToken(
                testKeyPair.getPrivate(),
                userId,
                "ROLE_USER",
                "crypto-exchange",
                Instant.now().plusSeconds(900));
    }

    private void stubOrderCreationSuccess() {
        wireMockServer.stubFor(
                post(urlEqualTo("/orders"))
                        .willReturn(
                                created()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"orderId\":\"order-123\",\"status\":\"NEW\"}")));
    }

    private void stubWalletBalanceSuccess() {
        wireMockServer.stubFor(
                get(urlEqualTo("/balances"))
                        .willReturn(
                                okJson(
                                                "{\"balances\":[{\"asset\":\"USDT\",\"available\":\"1000\"}]}")
                                        .withHeader("Content-Type", "application/json")));
    }

    private void stubPublicPairsSuccess() {
        wireMockServer.stubFor(
                get(urlEqualTo("/pairs/BTC_USDT"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\",\"status\":\"TRADING\"}")
                                        .withHeader("Content-Type", "application/json")));
    }

    @Test
    @DisplayName(
            "Simulate rapid order placement burst exceeding 10 orders/sec: verify 429 rejection and quota headers")
    void orderPlacement_burstExceeding10PerSec_shouldRejectWith429AndHeaders() throws Exception {
        stubOrderCreationSuccess();
        String userToken = createValidToken("trader-user-001");
        String orderPayload =
                "{\"symbol\":\"BTC_USDT\",\"side\":\"BUY\",\"price\":\"50000\",\"quantity\":\"0.1\"}";

        // Send 1 initial order: verify single token decrement from fresh capacity
        webTestClient
                .post()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(orderPayload)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_LIMIT, "10")
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, "9")
                .expectHeader()
                .exists(HeaderConstants.X_RATE_LIMIT_RESET);

        // Send rapid burst of 15 concurrent orders to saturate and exceed remaining tokens (9)
        int burstRequests = 15;
        List<CompletableFuture<EntityExchangeResult<byte[]>>> futures =
                new ArrayList<>(burstRequests);
        for (int i = 0; i < burstRequests; i++) {
            futures.add(
                    CompletableFuture.supplyAsync(
                            () ->
                                    webTestClient
                                            .post()
                                            .uri("/api/v1/trading/orders")
                                            .header(
                                                    HttpHeaders.AUTHORIZATION,
                                                    "Bearer " + userToken)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .bodyValue(orderPayload)
                                            .exchange()
                                            .expectBody()
                                            .returnResult()));
        }

        List<EntityExchangeResult<byte[]>> results =
                futures.stream().map(CompletableFuture::join).toList();

        long successCount = results.stream().filter(r -> r.getStatus().value() == 201).count();
        long throttledCount = results.stream().filter(r -> r.getStatus().value() == 429).count();

        assertThat(successCount + throttledCount).isEqualTo(burstRequests);
        assertThat(throttledCount).isGreaterThanOrEqualTo(1);

        // Verify successful responses contain standard limit headers
        results.stream()
                .filter(r -> r.getStatus().value() == 201)
                .forEach(
                        res -> {
                            assertThat(
                                            res.getResponseHeaders()
                                                    .getFirst(HeaderConstants.X_RATE_LIMIT_LIMIT))
                                    .isEqualTo("10");
                            assertThat(
                                            res.getResponseHeaders()
                                                    .getFirst(HeaderConstants.X_RATE_LIMIT_RESET))
                                    .isNotBlank();
                        });

        // Verify throttled response headers and RFC 7807 error payload
        EntityExchangeResult<byte[]> throttled =
                results.stream()
                        .filter(r -> r.getStatus().value() == 429)
                        .findFirst()
                        .orElseThrow();

        assertThat(throttled.getResponseHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_LIMIT))
                .isEqualTo("10");
        assertThat(throttled.getResponseHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_REMAINING))
                .isEqualTo("0");
        assertThat(throttled.getResponseHeaders().getFirst(HeaderConstants.X_RATE_LIMIT_RESET))
                .isNotBlank();
        assertThat(throttled.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
        assertThat(throttled.getResponseHeaders().getFirst(HeaderConstants.X_TRACE_ID))
                .isNotBlank();

        ApiErrorResponse error =
                objectMapper.readValue(throttled.getResponseBody(), ApiErrorResponse.class);
        assertThat(error).isNotNull();
        assertThat(error.status()).isEqualTo(429);
        assertThat(error.code()).isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED.name());
        assertThat(error.message()).isEqualTo("Rate limit exceeded. Please try again later.");
        assertThat(error.path()).isEqualTo("/api/v1/trading/orders");
        assertThat(error.traceId()).isNotBlank();
    }

    @Test
    @DisplayName("Should isolate rate limits between different users")
    void orderPlacement_userAThrottled_userBCanStillPlaceOrders() {
        stubOrderCreationSuccess();
        String tokenA = createValidToken("user-alpha");
        String tokenB = createValidToken("user-beta");
        String orderPayload =
                "{\"symbol\":\"BTC_USDT\",\"side\":\"BUY\",\"price\":\"50000\",\"quantity\":\"0.1\"}";

        // Exhaust quota for user A with 15 concurrent orders
        List<CompletableFuture<Integer>> futuresA = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            futuresA.add(
                    CompletableFuture.supplyAsync(
                            () ->
                                    webTestClient
                                            .post()
                                            .uri("/api/v1/trading/orders")
                                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenA)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .bodyValue(orderPayload)
                                            .exchange()
                                            .returnResult(Void.class)
                                            .getStatus()
                                            .value()));
        }
        List<Integer> statusesA = futuresA.stream().map(CompletableFuture::join).toList();
        long throttledCountA = statusesA.stream().filter(s -> s == 429).count();
        assertThat(throttledCountA).isGreaterThan(0);

        // User B has fresh quota and succeeds
        webTestClient
                .post()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenB)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(orderPayload)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_LIMIT, "10")
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, "9");
    }

    @Test
    @DisplayName(
            "Should enforce general account rate limit across trading queries and wallet endpoints")
    void generalEndpoints_shouldShareAccountRateLimitBucket() {
        stubWalletBalanceSuccess();
        wireMockServer.stubFor(
                get(urlEqualTo("/orders"))
                        .willReturn(okJson("[]").withHeader("Content-Type", "application/json")));

        String userToken = createValidToken("general-trader-01");

        // General limit configured to 5 in test properties
        // 3 calls to /api/v1/wallet/balances
        for (int i = 0; i < 3; i++) {
            webTestClient
                    .get()
                    .uri("/api/v1/wallet/balances")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HeaderConstants.X_RATE_LIMIT_LIMIT, "5")
                    .expectHeader()
                    .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, String.valueOf(4 - i));
        }

        // 2 calls to /api/v1/trading/orders (GET query) - sharing the general bucket!
        webTestClient
                .get()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, "1");

        webTestClient
                .get()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, "0");

        // 6th call to wallet balances must be throttled with 429
        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectBody(ApiErrorResponse.class)
                .value(
                        resp ->
                                assertThat(resp.code())
                                        .isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED.name()));
    }

    @Test
    @DisplayName(
            "Should maintain separate Redis token buckets for orders vs general account queries")
    void separateBuckets_ordersAndGeneralQueriesDoNotConsumeEachOther() {
        stubOrderCreationSuccess();
        stubWalletBalanceSuccess();
        String userToken = createValidToken("dual-bucket-user");

        // Consume 5 general quota tokens via rapid concurrent burst
        List<CompletableFuture<Void>> futures = new ArrayList<>(5);
        for (int i = 0; i < 5; i++) {
            futures.add(
                    CompletableFuture.runAsync(
                            () ->
                                    webTestClient
                                            .get()
                                            .uri("/api/v1/wallet/balances")
                                            .header(
                                                    HttpHeaders.AUTHORIZATION,
                                                    "Bearer " + userToken)
                                            .exchange()
                                            .expectStatus()
                                            .isOk()));
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        // General quota is now exhausted (returns 429)
        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .exchange()
                .expectStatus()
                .isEqualTo(429);

        // However, the orders bucket is completely untouched (still has full 10 tokens)!
        webTestClient
                .post()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(
                        "{\"symbol\":\"BTC_USDT\",\"side\":\"BUY\",\"price\":\"50000\",\"quantity\":\"0.1\"}")
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_LIMIT, "10")
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, "9");
    }

    @Test
    @DisplayName(
            "Should bypass user rate limiter for public trading endpoints without authentication")
    void publicTradingRoute_shouldBypassRateLimiterWithoutAuth() {
        stubPublicPairsSuccess();

        // Calling public endpoint /api/v1/trading/pairs/BTC_USDT without Authorization header
        webTestClient
                .get()
                .uri("/api/v1/trading/pairs/BTC_USDT")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.symbol")
                .isEqualTo("BTC_USDT");
    }

    @Test
    @DisplayName("Should bypass CORS preflight OPTIONS requests without consuming rate limit quota")
    void optionsPreflight_shouldBypassWithoutConsumingQuota() {
        webTestClient
                .method(HttpMethod.OPTIONS)
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization,Content-Type")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .doesNotExist(HeaderConstants.X_RATE_LIMIT_LIMIT);
    }
}
