package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.gateway.filter.HeaderSanitizationFilter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.jsonwebtoken.Jwts;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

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
        registry.add("jwt.public-key", () -> toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
    }

    private static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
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

    @Test
    @DisplayName("Should strip identity and reverse-proxy routing override headers")
    void shouldStripSpoofedAndProxyOverrideHeaders() {
        wireMockServer.stubFor(
                get(urlEqualTo("/balances"))
                        .willReturn(
                                okJson("{\"data\":[]}")
                                        .withHeader("Content-Type", "application/json")));

        webTestClient
                .get()
                .uri("/api/v1/wallet/balances")
                .header(HeaderConstants.X_USER_ID, "attacker-user-id")
                .header(HeaderConstants.X_USER_ROLE, "ADMIN")
                .header(HeaderSanitizationFilter.X_ORIGINAL_URL, "/internal/v1/wallets/reserve")
                .header(HeaderSanitizationFilter.X_REWRITE_URL, "/internal/v1/wallets/reserve")
                .header(HeaderSanitizationFilter.X_FORWARDED_PREFIX, "/internal")
                .header("X-Legit-Tracking", "valid-app-header")
                .exchange()
                .expectStatus()
                .isOk();

        wireMockServer.verify(
                getRequestedFor(urlEqualTo("/balances"))
                        .withoutHeader(HeaderConstants.X_USER_ID)
                        .withoutHeader(HeaderConstants.X_USER_ROLE)
                        .withoutHeader(HeaderSanitizationFilter.X_ORIGINAL_URL)
                        .withoutHeader(HeaderSanitizationFilter.X_REWRITE_URL)
                        .withHeader(
                                HeaderSanitizationFilter.X_FORWARDED_PREFIX,
                                equalTo("/api/v1/wallet"))
                        .withHeader("X-Legit-Tracking", equalTo("valid-app-header")));
    }

    @Test
    @DisplayName("Should saturate and throttle WebSocket control message flood (>5 msg/s)")
    void shouldThrottleWebSocketRateLimitSaturation() throws Exception {
        try (WsSession ws = new WsSession(wsClient, wsUri)) {
            String pingMessage = "{\"method\":\"PING\",\"id\":1}";
            for (int i = 0; i < 5; i++) {
                ws.send(pingMessage);
                String resp = ws.receive(5);
                assertThat(resp).isNotNull();
                JsonNode node = objectMapper.readTree(resp);
                assertThat(node.has("error")).isFalse();
            }

            // 6th message exceeding rate limit (5 msgs/s)
            ws.send(pingMessage);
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
        try (WsSession ws = new WsSession(wsClient, wsUri)) {
            // 1. Forged signature
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair evilPair = kpg.generateKeyPair();
            Instant now = Instant.now();

            String forgedToken =
                    Jwts.builder()
                            .issuer("crypto-exchange")
                            .subject("victim-user")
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
                            .subject("victim-user")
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
                            .subject("victim-user")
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

    private static class WsSession implements AutoCloseable {
        final BlockingQueue<String> incomingMessages = new LinkedBlockingQueue<>();
        final Sinks.Many<String> outgoingSink = Sinks.many().unicast().onBackpressureBuffer();
        final Disposable subscription;

        WsSession(ReactorNettyWebSocketClient client, URI uri) {
            this.subscription =
                    client.execute(
                                    uri,
                                    session -> {
                                        Mono<Void> send =
                                                session.send(
                                                        outgoingSink
                                                                .asFlux()
                                                                .map(session::textMessage));
                                        Mono<Void> receive =
                                                session.receive()
                                                        .map(WebSocketMessage::getPayloadAsText)
                                                        .doOnNext(incomingMessages::offer)
                                                        .then();
                                        return Mono.when(send, receive);
                                    })
                            .subscribe();
        }

        void send(String message) {
            outgoingSink.tryEmitNext(message);
        }

        String receive(long timeoutSeconds) throws InterruptedException {
            return incomingMessages.poll(timeoutSeconds, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            outgoingSink.tryEmitComplete();
            subscription.dispose();
        }
    }
}
