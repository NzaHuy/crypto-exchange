package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.created;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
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
import java.util.UUID;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Integration tests for Redis-backed rate limiting on auth endpoints (Issue #49). Verifies
 * brute-force throttling on login (5/min) and register (3/min), RFC 7807 error responses, header
 * presence, X-Forwarded-For anti-spoofing defense, and CORS bypass.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRateLimiterIT {

    private static WireMockServer wireMockServer;
    private static KeyPair testKeyPair;
    private static GenericContainer<?> redisContainer;

    @LocalServerPort private int port;

    @Autowired private ReactiveStringRedisTemplate redisTemplate;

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
        registry.add("gateway.rate-limit.auth.login.limit", () -> "5");
        registry.add("gateway.rate-limit.auth.login.window-seconds", () -> "60");
        registry.add("gateway.rate-limit.auth.register.limit", () -> "3");
        registry.add("gateway.rate-limit.auth.register.window-seconds", () -> "60");
        registry.add("gateway.rate-limit.trusted-proxies", () -> "127.0.0.1");

        // Redis setup: reuse local if available, else spin up Testcontainer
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
    }

    private static final String DEFAULT_LOGIN_PAYLOAD =
            "{\"email\":\"user@example.com\",\"password\":\"Secret123\"}";

    private void postRequests(String uri, String forwardedForHeader, String payload, int count) {
        for (int i = 0; i < count; i++) {
            webTestClient
                    .post()
                    .uri(uri)
                    .header("X-Forwarded-For", forwardedForHeader)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }

    private void stubLoginSuccess() {
        wireMockServer.stubFor(
                post(urlEqualTo("/login"))
                        .willReturn(
                                okJson("{\"token\":\"jwt-token\"}")
                                        .withHeader("Content-Type", "application/json")));
    }

    private void exhaustLoginQuota(String clientIp) {
        postRequests("/api/v1/auth/login", clientIp, DEFAULT_LOGIN_PAYLOAD, 5);
    }

    private ApiErrorResponse assertThrottledOnExcess(
            String uri, String clientIp, String payload, int limit, int expectedSuccessStatus) {
        for (int i = 0; i < limit; i++) {
            int expectedRemaining = (limit - 1) - i;
            webTestClient
                    .post()
                    .uri(uri)
                    .header("X-Forwarded-For", clientIp)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .exchange()
                    .expectStatus()
                    .isEqualTo(expectedSuccessStatus)
                    .expectHeader()
                    .valueEquals("X-RateLimit-Limit", String.valueOf(limit))
                    .expectHeader()
                    .valueEquals("X-RateLimit-Remaining", String.valueOf(expectedRemaining))
                    .expectHeader()
                    .exists("X-RateLimit-Reset");
        }

        return webTestClient
                .post()
                .uri(uri)
                .header("X-Forwarded-For", clientIp)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectHeader()
                .contentType(MediaType.APPLICATION_JSON)
                .expectHeader()
                .valueEquals("X-RateLimit-Limit", String.valueOf(limit))
                .expectHeader()
                .valueEquals("X-RateLimit-Remaining", "0")
                .expectHeader()
                .exists("X-RateLimit-Reset")
                .expectHeader()
                .exists("Retry-After")
                .expectBody(ApiErrorResponse.class)
                .returnResult()
                .getResponseBody();
    }

    @Test
    @DisplayName(
            "Should permit up to 5 login calls and throttle 6th with HTTP 429 ApiErrorResponse")
    void loginRateLimit_bruteForceRapidCalls_throttlesOnSixthRequest() {
        stubLoginSuccess();

        String clientIp = "198.51.100.10";
        String loginPayload = "{\"email\":\"user@example.com\",\"password\":\"Secret123\"}";

        ApiErrorResponse error =
                assertThrottledOnExcess("/api/v1/auth/login", clientIp, loginPayload, 5, 200);

        assertThat(error).isNotNull();
        assertThat(error.status()).isEqualTo(429);
        assertThat(error.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(error.message()).isEqualTo("Rate limit exceeded. Please try again later.");
        assertThat(error.path()).isEqualTo("/api/v1/auth/login");
        assertThat(error.traceId()).isNotBlank();
    }

    @Test
    @DisplayName(
            "Should permit up to 5 login/2fa calls without Bearer auth and throttle 6th with HTTP 429")
    void login2faRateLimit_bruteForceRapidCalls_throttlesOnSixthRequest() {
        wireMockServer.stubFor(
                post(urlEqualTo("/login/2fa"))
                        .willReturn(
                                okJson("{\"data\":{\"accessToken\":\"jwt\"}}")
                                        .withHeader("Content-Type", "application/json")));

        String clientIp = "198.51.100.11";
        String payload = "{\"tempToken\":\"temp.jwt\",\"totpCode\":\"123456\"}";

        ApiErrorResponse error =
                assertThrottledOnExcess("/api/v1/auth/login/2fa", clientIp, payload, 5, 200);

        assertThat(error).isNotNull();
        assertThat(error.status()).isEqualTo(429);
        assertThat(error.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(error.path()).isEqualTo("/api/v1/auth/login/2fa");
    }

    @Test
    @DisplayName(
            "Should permit up to 5 authenticated 2fa/disable calls, throttle 6th with HTTP 429, and isolate quota from login/2fa")
    void disable2faRateLimit_bruteForceRapidCalls_throttlesOnSixthAndIsolatesFromLogin2fa() {
        wireMockServer.stubFor(
                post(urlEqualTo("/2fa/disable"))
                        .willReturn(
                                okJson("{\"data\":{\"enabled\":false}}")
                                        .withHeader("Content-Type", "application/json")));
        wireMockServer.stubFor(
                post(urlEqualTo("/login/2fa"))
                        .willReturn(
                                okJson("{\"data\":{\"accessToken\":\"jwt\"}}")
                                        .withHeader("Content-Type", "application/json")));

        String clientIp = "198.51.100.12";
        String accessToken =
                TestJwtUtils.createToken(
                        testKeyPair.getPrivate(),
                        UUID.randomUUID().toString(),
                        "ROLE_USER",
                        "crypto-exchange",
                        Instant.now().plusSeconds(900));
        String disablePayload = "{\"totpCode\":\"123456\"}";

        for (int i = 0; i < 5; i++) {
            int expectedRemaining = 4 - i;
            webTestClient
                    .post()
                    .uri("/api/v1/auth/2fa/disable")
                    .header("X-Forwarded-For", clientIp)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(disablePayload)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("X-RateLimit-Limit", "5")
                    .expectHeader()
                    .valueEquals("X-RateLimit-Remaining", String.valueOf(expectedRemaining))
                    .expectHeader()
                    .exists("X-RateLimit-Reset");
        }

        ApiErrorResponse error =
                webTestClient
                        .post()
                        .uri("/api/v1/auth/2fa/disable")
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(disablePayload)
                        .exchange()
                        .expectStatus()
                        .isEqualTo(429)
                        .expectHeader()
                        .valueEquals("X-RateLimit-Remaining", "0")
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(error).isNotNull();
        assertThat(error.status()).isEqualTo(429);
        assertThat(error.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(error.path()).isEqualTo("/api/v1/auth/2fa/disable");

        // Quota for /login/2fa from the same IP must remain unaffected
        webTestClient
                .post()
                .uri("/api/v1/auth/login/2fa")
                .header("X-Forwarded-For", clientIp)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"tempToken\":\"temp.jwt\",\"totpCode\":\"123456\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("X-RateLimit-Remaining", "4");
    }

    @Test
    @DisplayName(
            "Should permit up to 3 register calls and throttle 4th with HTTP 429 ApiErrorResponse")
    void registerRateLimit_rapidCalls_throttlesOnFourthRequest() {
        wireMockServer.stubFor(
                post(urlEqualTo("/register"))
                        .willReturn(
                                created()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"userId\":\"uuid-123\"}")));

        String clientIp = "198.51.100.20";
        String registerPayload = "{\"email\":\"new@example.com\",\"password\":\"Secret123\"}";

        ApiErrorResponse error =
                assertThrottledOnExcess("/api/v1/auth/register", clientIp, registerPayload, 3, 201);

        assertThat(error).isNotNull();
        assertThat(error.status()).isEqualTo(429);
        assertThat(error.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(error.message()).isEqualTo("Rate limit exceeded. Please try again later.");
        assertThat(error.path()).isEqualTo("/api/v1/auth/register");
        assertThat(error.traceId()).isNotBlank();
    }

    @Test
    @DisplayName("Should isolate rate limit quotas between different client IPs")
    void rateLimit_differentIps_isolatedQuotas() {
        stubLoginSuccess();

        String ip1 = "198.51.100.30";
        String ip2 = "198.51.100.31";
        String payload = "{\"email\":\"user@example.com\",\"password\":\"Secret123\"}";

        // IP 1 exhausts all 5 tokens
        exhaustLoginQuota(ip1);

        // IP 1 is blocked
        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", ip1)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isEqualTo(429);

        // IP 2 is completely unaffected and has full quota
        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", ip2)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("X-RateLimit-Remaining", "4");
    }

    @Test
    @DisplayName("Should bypass CORS preflight OPTIONS requests without consuming quota")
    void rateLimit_corsPreflightOptions_doesNotConsumeQuota() {
        stubLoginSuccess();

        String clientIp = "198.51.100.40";

        // Send 10 preflight OPTIONS requests
        for (int i = 0; i < 10; i++) {
            webTestClient
                    .options()
                    .uri("/api/v1/auth/login")
                    .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                    .header("X-Forwarded-For", clientIp)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }

        // First POST request must still have remaining = 4 (only 1 consumed)
        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", clientIp)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"user@example.com\",\"password\":\"Secret123\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("X-RateLimit-Limit", "5")
                .expectHeader()
                .valueEquals("X-RateLimit-Remaining", "4");
    }

    @Test
    @DisplayName("Should not throttle non-login and non-register auth endpoints like refresh")
    void rateLimit_refreshEndpoint_notThrottledByLoginOrRegisterLimit() {
        wireMockServer.stubFor(
                post(urlEqualTo("/refresh"))
                        .willReturn(
                                okJson("{\"token\":\"new-jwt-token\"}")
                                        .withHeader("Content-Type", "application/json")));

        String clientIp = "198.51.100.50";

        // Call /refresh 6 times (exceeding login 5 limit)
        for (int i = 0; i < 6; i++) {
            webTestClient
                    .post()
                    .uri("/api/v1/auth/refresh")
                    .header("X-Forwarded-For", clientIp)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"refreshToken\":\"refresh-token-value\"}")
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }

    @Test
    @DisplayName("Should correlate X-Trace-Id in 429 response when rate limit exceeded")
    void rateLimit_errorResponse_correlatesTraceId() {
        stubLoginSuccess();

        String clientIp = "198.51.100.60";
        String customTraceId = "rate-limit-trace-99999";
        String payload = "{\"email\":\"user@example.com\",\"password\":\"Secret123\"}";

        // Exhaust quota
        exhaustLoginQuota(clientIp);

        // 6th call with custom trace id
        ApiErrorResponse error =
                webTestClient
                        .post()
                        .uri("/api/v1/auth/login")
                        .header("X-Forwarded-For", clientIp)
                        .header(HeaderConstants.X_TRACE_ID, customTraceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(payload)
                        .exchange()
                        .expectStatus()
                        .isEqualTo(429)
                        .expectHeader()
                        .valueEquals(HeaderConstants.X_TRACE_ID, customTraceId)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(error).isNotNull();
        assertThat(error.traceId()).isEqualTo(customTraceId);
    }

    @Test
    @DisplayName(
            "Should prevent rate limit bypass when attacker prepends spoofed IPs in X-Forwarded-For")
    void rateLimit_spoofedXForwardedForPrepended_cannotBypassLimit() {
        stubLoginSuccess();

        String realAttackerIp = "198.51.100.70";
        String payload = "{\"email\":\"attacker@example.com\",\"password\":\"Secret123\"}";

        // Attacker rotates prepended spoofed IP on each request
        for (int i = 0; i < 5; i++) {
            webTestClient
                    .post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", "10.0.0." + i + ", " + realAttackerIp)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }

        // 6th request with yet another spoofed IP must still be throttled by realAttackerIp
        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", "10.0.0.99, " + realAttackerIp)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isEqualTo(429);
    }

    @Test
    @DisplayName("Should prevent rate limit bypass when ephemeral ports rotate in X-Forwarded-For")
    void rateLimit_ephemeralPortsInXForwardedFor_cannotBypassLimit() {
        stubLoginSuccess();

        String realClientIp = "198.51.100.80";
        String payload = "{\"email\":\"client@example.com\",\"password\":\"Secret123\"}";

        // Client connection ports rotate 54321..54325
        for (int i = 0; i < 5; i++) {
            webTestClient
                    .post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", realClientIp + ":" + (54320 + i))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }

        // 6th request with port 54326 must be throttled
        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", realClientIp + ":54326")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isEqualTo(429);
    }

    @Test
    @DisplayName("Should throttle requests with trailing slash on auth endpoints")
    void rateLimit_trailingSlashRoute_enforcesRateLimit() {
        stubLoginSuccess();

        String clientIp = "198.51.100.85";
        String payload = "{\"email\":\"user@example.com\",\"password\":\"Secret123\"}";

        postRequests("/api/v1/auth/login/", clientIp, payload, 5);

        // 6th request to /login/ must be throttled with 429
        webTestClient
                .post()
                .uri("/api/v1/auth/login/")
                .header("X-Forwarded-For", clientIp)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isEqualTo(429);
    }

    @Test
    @DisplayName("Should prevent spoofing when multiple X-Forwarded-For header lines are present")
    void rateLimit_multipleXForwardedForHeaderLines_preventsSpoofing() {
        stubLoginSuccess();

        String realAttackerIp = "198.51.100.90";
        String payload = "{\"email\":\"attacker@example.com\",\"password\":\"Secret123\"}";

        for (int i = 0; i < 5; i++) {
            webTestClient
                    .post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", "10.0.0." + i) // attacker header line
                    .header("X-Forwarded-For", realAttackerIp) // proxy appended header line
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(payload)
                    .exchange()
                    .expectStatus()
                    .isOk();
        }

        // 6th request with rotating attacker header line must still be throttled
        webTestClient
                .post()
                .uri("/api/v1/auth/login")
                .header("X-Forwarded-For", "10.0.0.99")
                .header("X-Forwarded-For", realAttackerIp)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .exchange()
                .expectStatus()
                .isEqualTo(429);
    }
}
