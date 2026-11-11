package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.cryptoexchange.gateway.websocket.TestWebSocketClientSession;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.jsonwebtoken.Jwts;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;

/**
 * Comprehensive security integration tests for API Gateway perimeter defense, OWASP bypass
 * resistance, reverse proxy header sanitization, token tampering protection, and WebSocket rate
 * limiting saturation.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewaySecurityIT {

    private static WireMockServer wireMockServer;
    private static KeyPair testKeyPair;

    @LocalServerPort private int port;

    private WebTestClient webTestClient;
    private ObjectMapper objectMapper;
    private ReactorNettyWebSocketClient wsClient;
    private URI wsUri;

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
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("gateway.routes.auth-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.trading-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.wallet-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.market-data-service-url", () -> wireMockServer.baseUrl());
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
    }

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();
        webTestClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        objectMapper = new ObjectMapper();
        wsClient = new ReactorNettyWebSocketClient();
        wsUri = URI.create("ws://localhost:" + port + "/ws");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal",
                "/internal/",
                "/internal/v1/wallets/reserve",
                "/api/v1/wallet/internal",
                "/api/v1/wallet/internal/",
                "/api/v1/wallet/internal/reserve",
                "/api/v1/auth/internal",
                "/api/v1/auth/internal/users",
                "/api/v1/wallet/%69%6e%74%65%72%6e%61%6c/reserve",
                "/api/v1/wallet%2finternal%2freserve",
                "/api/v1/wallet%252finternal%252freserve",
                "/api/v1/wallet/../internal/test",
                "/api/v1/wallet/./internal",
                "/api/v1/wallet//internal",
                "/api/v1/wallet///internal/reserve",
                "/api/v1/wallet//internal//reserve",
                "/api/v1/wallet;matrix=test/internal",
                "/api/v1/wallet/transfers/internal",
                "/api/v1/wallet/internal?asset=BTC",
                "/API/V1/WALLET/INTERNAL/RESERVE",
                "/api/v1/wallet%00internal"
            })
    @DisplayName("Should reject path traversal, URL-encoding bypass, and internal API attacks")
    void shouldBlockInternalEndpointBypassMatrix(String attackPath) {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri(attackPath)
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
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    private String createValidToken(String userId, String role) {
        return TestJwtUtils.createToken(
                testKeyPair.getPrivate(),
                userId,
                role,
                "crypto-exchange",
                Instant.now().plusSeconds(900));
    }

    @Test
    @DisplayName(
            "Should strip identity and reverse-proxy routing override headers on public routes")
    void shouldStripSpoofedAndProxyOverrideHeaders() {
        wireMockServer.stubFor(
                get(urlEqualTo("/trades"))
                        .willReturn(
                                okJson("{\"data\":[]}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/trades")
                .header(HeaderConstants.X_USER_ID, "attacker-user-id")
                .header(HeaderConstants.X_USER_ROLE, "ADMIN")
                .header(HeaderConstants.X_ORIGINAL_URL, "/internal/v1/wallets/reserve")
                .header(HeaderConstants.X_REWRITE_URL, "/internal/v1/wallets/reserve")
                .header(HeaderConstants.X_FORWARDED_PREFIX, "/internal")
                .header("X-Legit-Tracking", "valid-app-header")
                .exchange()
                .expectStatus()
                .isOk();

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/trades"))
                        .withoutHeader(HeaderConstants.X_USER_ID)
                        .withoutHeader(HeaderConstants.X_USER_ROLE)
                        .withoutHeader(HeaderConstants.X_ORIGINAL_URL)
                        .withoutHeader(HeaderConstants.X_REWRITE_URL)
                        .withHeader(HeaderConstants.X_FORWARDED_PREFIX, equalTo("/api/v1/market"))
                        .withHeader("X-Legit-Tracking", equalTo("valid-app-header")));
    }

    @Test
    @DisplayName(
            "Should propagate verified identity headers and original Authorization header when token is valid")
    void shouldPropagateVerifiedIdentityHeadersWhenTokenIsValid() {
        wireMockServer.stubFor(
                get(urlEqualTo("/balances"))
                        .willReturn(
                                okJson("{\"data\":[{\"asset\":\"BTC\",\"amount\":1.5}]}")
                                        .withHeader("Content-Type", "application/json")));

        String userId = UUID.randomUUID().toString();
        String validToken = createValidToken(userId, "ROLE_TRADER");

        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.data[0].asset")
                .isEqualTo("BTC");

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/balances"))
                        .withHeader(HeaderConstants.X_USER_ID, equalTo(userId))
                        .withHeader(HeaderConstants.X_USER_ROLE, equalTo("ROLE_TRADER"))
                        .withHeader(HttpHeaders.AUTHORIZATION, equalTo("Bearer " + validToken)));
    }

    @Test
    @DisplayName("Should override spoofed identity headers with verified claims from token")
    void shouldOverrideSpoofedIdentityHeadersWithVerifiedClaimsFromToken() {
        wireMockServer.stubFor(
                get(urlEqualTo("/balances"))
                        .willReturn(
                                okJson("{\"data\":[]}")
                                        .withHeader("Content-Type", "application/json")));

        String userId = UUID.randomUUID().toString();
        String validToken = createValidToken(userId, "ROLE_USER");

        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                .header(HeaderConstants.X_USER_ID, "attacker-injected-id")
                .header(HeaderConstants.X_USER_ROLE, "ROLE_ADMIN")
                .exchange()
                .expectStatus()
                .isOk();

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/balances"))
                        .withHeader(HeaderConstants.X_USER_ID, equalTo(userId))
                        .withHeader(HeaderConstants.X_USER_ROLE, equalTo("ROLE_USER")));
    }

    @Test
    @DisplayName(
            "Should reject protected endpoint when Authorization header is missing (401 UNAUTHORIZED)")
    void shouldRejectProtectedEndpointWithoutAuthorizationHeader() {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/wallet/balances")
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("UNAUTHORIZED");
        assertThat(response.message()).isEqualTo("Authentication token required");
        assertThat(response.path()).isEqualTo("/api/v1/wallet/balances");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName(
            "Should reject protected endpoint with non-Bearer Authorization header (401 UNAUTHORIZED)")
    void shouldRejectProtectedEndpointWithNonBearerAuthorizationHeader() {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("UNAUTHORIZED");
        assertThat(response.message()).isEqualTo("Bearer authentication required");
        assertThat(response.path()).isEqualTo("/api/v1/wallet/balances");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should reject protected endpoint with expired token (401 TOKEN_EXPIRED)")
    void shouldRejectProtectedEndpointWithExpiredToken() {
        String expiredToken =
                TestJwtUtils.createToken(
                        testKeyPair.getPrivate(),
                        UUID.randomUUID().toString(),
                        "ROLE_USER",
                        "crypto-exchange",
                        Instant.now().minusSeconds(100));

        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("TOKEN_EXPIRED");
        assertThat(response.message()).isEqualTo("Authentication token has expired");
        assertThat(response.path()).isEqualTo("/api/v1/wallet/balances");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should reject protected endpoint with forged token signature (401 TOKEN_INVALID)")
    void shouldRejectProtectedEndpointWithForgedTokenSignature() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair evilPair = kpg.generateKeyPair();

        String forgedToken =
                TestJwtUtils.createToken(
                        evilPair.getPrivate(),
                        UUID.randomUUID().toString(),
                        "ROLE_ADMIN",
                        "crypto-exchange",
                        Instant.now().plusSeconds(900));

        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken)
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("TOKEN_INVALID");
        assertThat(response.message()).isEqualTo("Authentication token is invalid");
        assertThat(response.path()).isEqualTo("/api/v1/wallet/balances");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should reject protected endpoint with wrong token issuer (401 TOKEN_INVALID)")
    void shouldRejectProtectedEndpointWithWrongIssuer() {
        String wrongIssuerToken =
                TestJwtUtils.createToken(
                        testKeyPair.getPrivate(),
                        UUID.randomUUID().toString(),
                        "ROLE_USER",
                        "untrusted-issuer",
                        Instant.now().plusSeconds(900));

        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuerToken)
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("TOKEN_INVALID");
        assertThat(response.message()).isEqualTo("Authentication token is invalid");
        assertThat(response.path()).isEqualTo("/api/v1/wallet/balances");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should reject protected endpoint with non-ACCESS token type (401 TOKEN_INVALID)")
    void shouldRejectProtectedEndpointWithNonAccessTokenType() {
        Instant now = Instant.now();
        String refreshToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject(UUID.randomUUID().toString())
                        .claim("role", "ROLE_USER")
                        .claim("type", "REFRESH")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(3600)))
                        .signWith(testKeyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/wallet/balances")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshToken)
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("TOKEN_INVALID");
        assertThat(response.message()).isEqualTo("Authentication token is invalid");
        assertThat(response.path()).isEqualTo("/api/v1/wallet/balances");
        assertThat(response.traceId()).isNotBlank();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName(
            "Should reject path traversal bypass attempt targeting protected endpoint without token (401)")
    void shouldRejectPathTraversalBypassAttemptAgainstProtectedEndpoint() {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri("/api/v1/market/../wallet/balances")
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.code()).isEqualTo("UNAUTHORIZED");
        assertThat(response.path()).isEqualTo("/api/v1/market/../wallet/balances");

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should allow whitelisted public endpoints without token")
    void shouldAllowWhitelistedPublicEndpointsWithoutToken() {
        wireMockServer.stubFor(
                get(urlEqualTo("/trades"))
                        .willReturn(
                                okJson("{\"trades\":[]}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/market/trades")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.trades")
                .isArray();

        wireMockServer.verify(getRequestedFor(urlEqualTo("/trades")));
    }

    @Test
    @DisplayName("Should bypass CORS preflight OPTIONS requests without token")
    void shouldBypassCorsPreflightOptionsRequestsWithoutToken() {
        webTestClient
                .options()
                .uri("/api/v1/wallet/balances")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");
    }

    @Test
    @DisplayName("Should saturate and throttle WebSocket control message flood (>5 msg/s)")
    void shouldThrottleWebSocketRateLimitSaturation() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(wsClient, wsUri)) {
            String controlMessage = "{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":1}";
            for (int i = 0; i < 5; i++) {
                ws.send(controlMessage);
                String resp = ws.receive(5);
                assertThat(resp).isNotNull();
                JsonNode node = objectMapper.readTree(resp);
                assertThat(node.has("error")).isFalse();
            }

            // 6th message exceeding rate limit (5 msgs/s)
            ws.send(controlMessage);
            String throttledResp = ws.receive(5);
            assertThat(throttledResp).isNotNull();
            JsonNode throttledNode = objectMapper.readTree(throttledResp);
            assertThat(throttledNode.has("error")).isTrue();
            assertThat(throttledNode.get("error").get("code").asInt()).isEqualTo(-32000);
            assertThat(throttledNode.get("error").get("message").asText())
                    .contains("Rate limit exceeded");
        }
    }

    @Test
    @DisplayName("Should reject tampered, expired, and non-ACCESS tokens on WebSocket AUTH")
    void shouldRejectTamperedAndExpiredTokensOnWsAuth() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(wsClient, wsUri)) {
            // 1. Forged signature
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair evilPair = kpg.generateKeyPair();
            Instant now = Instant.now();

            String forgedToken =
                    Jwts.builder()
                            .issuer("crypto-exchange")
                            .subject(UUID.randomUUID().toString())
                            .claim("role", "ROLE_USER")
                            .claim("type", "ACCESS")
                            .issuedAt(Date.from(now))
                            .expiration(Date.from(now.plusSeconds(3600)))
                            .signWith(evilPair.getPrivate(), Jwts.SIG.RS256)
                            .compact();

            ws.send("{\"method\":\"AUTH\",\"params\":[\"" + forgedToken + "\"],\"id\":1}");
            String forgedResp = ws.receive(5);
            assertThat(forgedResp).isNotNull();
            JsonNode forgedNode = objectMapper.readTree(forgedResp);
            assertThat(forgedNode.get("error").get("code").asInt()).isEqualTo(-32001);

            // 2. Expired token
            String expiredToken =
                    Jwts.builder()
                            .issuer("crypto-exchange")
                            .subject(UUID.randomUUID().toString())
                            .claim("role", "ROLE_USER")
                            .claim("type", "ACCESS")
                            .issuedAt(Date.from(now.minusSeconds(3600)))
                            .expiration(Date.from(now.minusSeconds(100)))
                            .signWith(testKeyPair.getPrivate(), Jwts.SIG.RS256)
                            .compact();

            ws.send("{\"method\":\"AUTH\",\"params\":[\"" + expiredToken + "\"],\"id\":2}");
            String expiredResp = ws.receive(5);
            assertThat(expiredResp).isNotNull();
            JsonNode expiredNode = objectMapper.readTree(expiredResp);
            assertThat(expiredNode.get("error").get("code").asInt()).isEqualTo(-32001);

            // 3. Non-ACCESS token type (e.g. REFRESH)
            String refreshToken =
                    Jwts.builder()
                            .issuer("crypto-exchange")
                            .subject(UUID.randomUUID().toString())
                            .claim("role", "ROLE_USER")
                            .claim("type", "REFRESH")
                            .issuedAt(Date.from(now))
                            .expiration(Date.from(now.plusSeconds(3600)))
                            .signWith(testKeyPair.getPrivate(), Jwts.SIG.RS256)
                            .compact();

            ws.send("{\"method\":\"AUTH\",\"params\":[\"" + refreshToken + "\"],\"id\":3}");
            String refreshResp = ws.receive(5);
            assertThat(refreshResp).isNotNull();
            JsonNode refreshNode = objectMapper.readTree(refreshResp);
            assertThat(refreshNode.get("error").get("code").asInt()).isEqualTo(-32001);
        }
    }

    @Test
    @DisplayName(
            "Security Integration: Register -> Login -> access protected endpoint -> verify X-User-Id arrives downstream")
    void shouldPropagateVerifiedIdentityAfterRegisterAndLoginFlow() throws Exception {
        UUID userId = UUID.randomUUID();
        String role = "ROLE_USER";
        String serverIssuedToken = createValidToken(userId.toString(), role);

        // 1. Stub Auth Service register
        wireMockServer.stubFor(
                post(urlEqualTo("/register"))
                        .willReturn(
                                okJson(
                                                "{\"status\":\"SUCCESS\",\"data\":{\"email\":\"trader@example.com\"}}")
                                        .withStatus(201)
                                        .withHeader("Content-Type", "application/json")));

        // 2. Stub Auth Service login returning issued JWT
        wireMockServer.stubFor(
                post(urlEqualTo("/login"))
                        .willReturn(
                                okJson(
                                                "{\"status\":\"SUCCESS\",\"data\":{\"accessToken\":\""
                                                        + serverIssuedToken
                                                        + "\",\"tokenType\":\"Bearer\"}}")
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")));

        // 3. Stub Trading Service protected endpoint
        wireMockServer.stubFor(
                get(urlEqualTo("/orders"))
                        .willReturn(
                                okJson("{\"status\":\"SUCCESS\",\"data\":[]}")
                                        .withHeader("Content-Type", "application/json")));

        // Execute Register through Gateway
        webTestClient
                .post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"trader@example.com\",\"password\":\"SecureP@ss123\"}")
                .exchange()
                .expectStatus()
                .isCreated();

        // Execute Login through Gateway and extract issued access token
        String loginResponseBody =
                webTestClient
                        .post()
                        .uri("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(
                                "{\"email\":\"trader@example.com\",\"password\":\"SecureP@ss123\"}")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(loginResponseBody).isNotNull();
        JsonNode loginJson = objectMapper.readTree(loginResponseBody);
        String extractedToken = loginJson.path("data").path("accessToken").asText();
        assertThat(extractedToken).isEqualTo(serverIssuedToken);

        // Access protected endpoint through Gateway with the extracted access token
        webTestClient
                .get()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + extractedToken)
                .exchange()
                .expectStatus()
                .isOk();

        // Verify downstream trading service received verified identity headers
        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/orders"))
                        .withHeader(HeaderConstants.X_USER_ID, equalTo(userId.toString()))
                        .withHeader(HeaderConstants.X_USER_ROLE, equalTo(role)));
    }
}
