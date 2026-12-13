package com.cryptoexchange.gateway.websocket.handler;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.security.GatewayJwtValidator;
import com.cryptoexchange.gateway.websocket.auth.DefaultWebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.auth.WebSocketTokenValidator;
import com.cryptoexchange.gateway.websocket.config.GatewayJwtProperties;
import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import com.cryptoexchange.gateway.websocket.model.JsonRpcError;
import com.cryptoexchange.gateway.websocket.registry.DefaultWebSocketSubscriptionRegistry;
import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;

class JsonRpcProtocolHandlerTest {

    private ObjectMapper objectMapper;
    private WebSocketSubscriptionRegistry registry;
    private JsonRpcProtocolHandler handler;
    private KeyPair keyPair;

    private static String toPem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    @BeforeEach
    void setUp() throws Exception {
        objectMapper = new ObjectMapper();
        GatewayWebSocketProperties properties = GatewayWebSocketProperties.DEFAULT;
        registry =
                new DefaultWebSocketSubscriptionRegistry(
                        objectMapper, properties, Clock.systemUTC());

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        keyPair = kpg.generateKeyPair();

        GatewayJwtProperties jwtProperties =
                new GatewayJwtProperties(toPem(keyPair.getPublic()), "crypto-exchange");
        WebSocketTokenValidator tokenValidator =
                new DefaultWebSocketTokenValidator(new GatewayJwtValidator(jwtProperties));
        WebSocketRateLimiter rateLimiter = new DefaultWebSocketRateLimiter(properties);
        handler =
                new JsonRpcProtocolHandler(
                        objectMapper, registry, tokenValidator, rateLimiter, properties);

        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);
    }

    @Test
    @DisplayName("Should return PARSE_ERROR (-32700) for malformed JSON")
    void shouldReturnParseErrorForMalformedJson() throws Exception {
        String response = handler.handle("session-1", "{invalid json");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.PARSE_ERROR);
        assertThat(node.get("error").get("message").asText()).isEqualTo("Invalid JSON payload");
        assertThat(node.get("id").isNull()).isTrue();
    }

    @Test
    @DisplayName("Should return INVALID_REQUEST (-32600) when payload is not a JSON object")
    void shouldReturnInvalidRequestWhenNotObject() throws Exception {
        String response = handler.handle("session-1", "[\"not an object\"]");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(node.get("id").isNull()).isTrue();
    }

    @Test
    @DisplayName("Should return INVALID_REQUEST (-32600) when jsonrpc version is not 2.0")
    void shouldReturnInvalidRequestWhenJsonRpcVersionInvalid() throws Exception {
        String invalidVersionResponse =
                handler.handle("session-1", "{\"jsonrpc\":\"1.0\",\"method\":\"PING\",\"id\":1}");
        JsonNode node = objectMapper.readTree(invalidVersionResponse);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(node.get("error").get("message").asText())
                .contains("Invalid JSON-RPC protocol version");
        assertThat(node.get("id").asLong()).isEqualTo(1L);

        String nonTextualVersionResponse =
                handler.handle("session-1", "{\"jsonrpc\":2.0,\"method\":\"PING\",\"id\":2}");
        JsonNode nonTextualNode = objectMapper.readTree(nonTextualVersionResponse);
        assertThat(nonTextualNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(nonTextualNode.get("id").asLong()).isEqualTo(2L);

        String validResponse =
                handler.handle("session-1", "{\"jsonrpc\":\"2.0\",\"method\":\"PING\",\"id\":3}");
        JsonNode validNode = objectMapper.readTree(validResponse);
        assertThat(validNode.get("result").asText()).isEqualTo("PONG");
        assertThat(validNode.get("id").asLong()).isEqualTo(3L);
    }

    @Test
    @DisplayName("Should return INVALID_REQUEST (-32600) when method is missing or invalid")
    void shouldReturnInvalidRequestWhenMethodMissing() throws Exception {
        String response = handler.handle("session-1", "{\"id\":1}");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(node.get("id").asLong()).isEqualTo(1L);

        // Payload with no method and no id must return -32600 Invalid Request with null id
        String emptyResponse = handler.handle("session-1", "{}");
        assertThat(emptyResponse).isNotNull();
        JsonNode emptyNode = objectMapper.readTree(emptyResponse);
        assertThat(emptyNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_REQUEST);
        assertThat(emptyNode.get("id").isNull()).isTrue();
    }

    @Test
    @DisplayName("Should return METHOD_NOT_FOUND (-32601) for unknown method")
    void shouldReturnMethodNotFoundForUnknownMethod() throws Exception {
        String response = handler.handle("session-1", "{\"method\":\"UNKNOWN\",\"id\":2}");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.METHOD_NOT_FOUND);
        assertThat(node.get("id").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("Should handle PING and respond with PONG")
    void shouldHandlePingAndRespondWithPong() throws Exception {
        String response = handler.handle("session-1", "{\"method\":\"PING\",\"id\":3}");

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("result").asText()).isEqualTo("PONG");
        assertThat(node.get("id").asLong()).isEqualTo(3L);
        assertThat(node.has("error")).isFalse();
    }

    @Test
    @DisplayName("Should drop PING notification without id per JSON-RPC 2.0 section 4.1")
    void shouldDropPingNotificationWithoutId() {
        String response = handler.handle("session-1", "{\"method\":\"PING\"}");
        assertThat(response).isNull();
    }

    @Test
    @DisplayName("Should handle keepalive PONG and not respond")
    void shouldHandlePongAndNotRespond() {
        String response = handler.handle("session-1", "{\"method\":\"PONG\",\"id\":99}");
        assertThat(response).isNull();
    }

    @Test
    @DisplayName("Should handle SUBSCRIBE and add streams to active subscriptions")
    void shouldHandleSubscribeSuccessfully() throws Exception {
        String subPayload =
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\",\"btcusdt@ticker\"],\"id\":4}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(node.get("id").asLong()).isEqualTo(4L);
        assertThat(node.has("error")).isFalse();
        assertThat(node.get("result").isNull()).isTrue();
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactly("btcusdt@ticker", "btcusdt@trade");
    }

    @Test
    @DisplayName("Should not reply to Notifications (requests without id member)")
    void shouldNotReplyToNotifications() {
        String subNotification = "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\"]}";
        String response = handler.handle("session-1", subNotification);
        assertThat(response).isNull();
        assertThat(registry.getSubscriptions("session-1")).contains("btcusdt@trade");
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when SUBSCRIBE params is not an array")
    void shouldReturnInvalidParamsWhenParamsNotArray() throws Exception {
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":\"not-array\",\"id\":5}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("must be an array");
        assertThat(node.get("id").asLong()).isEqualTo(5L);
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when stream format does not match syntax")
    void shouldReturnInvalidParamsWhenStreamFormatInvalid() throws Exception {
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":[\"invalid-format\"],\"id\":6}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("Invalid stream format");
        assertThat(node.get("id").asLong()).isEqualTo(6L);
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS (-32602) when max subscriptions limit is exceeded")
    void shouldReturnInvalidParamsWhenLimitExceeded() throws Exception {
        List<String> streams = new ArrayList<>();
        for (int i = 0; i < GatewayWebSocketProperties.DEFAULT_MAX_SUBSCRIPTIONS; i++) {
            streams.add("sym" + i + "@trade");
        }
        registry.subscribe("session-1", streams);

        String overflowPayload =
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"overflow@trade\"],\"id\":99}";
        String response = handler.handle("session-1", overflowPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(node.get("error").get("message").asText()).contains("limit exceeded");
    }

    @Test
    @DisplayName("Should handle LIST_SUBSCRIPTIONS and return active streams")
    void shouldHandleListSubscriptions() throws Exception {
        registry.subscribe("session-1", List.of("btcusdt@trade", "ethusdt@kline_1m"));

        String listPayload = "{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":7}";
        String response = handler.handle("session-1", listPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("id").asLong()).isEqualTo(7L);
        assertThat(node.get("result").isArray()).isTrue();
        assertThat(node.get("result").get(0).asText()).isEqualTo("btcusdt@trade");
        assertThat(node.get("result").get(1).asText()).isEqualTo("ethusdt@kline_1m");
    }

    @Test
    @DisplayName("Should handle UNSUBSCRIBE and remove streams")
    void shouldHandleUnsubscribe() throws Exception {
        registry.subscribe("session-1", List.of("btcusdt@trade", "btcusdt@ticker"));

        String unsubPayload =
                "{\"method\":\"UNSUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":8}";
        String response = handler.handle("session-1", unsubPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("result").isNull()).isTrue();
        assertThat(node.get("id").asLong()).isEqualTo(8L);
        assertThat(registry.getSubscriptions("session-1")).containsExactly("btcusdt@ticker");
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS for invalid UNSUBSCRIBE params")
    void shouldReturnInvalidParamsForInvalidUnsubscribeParams() throws Exception {
        String invalidUnsub =
                handler.handle("session-1", "{\"method\":\"UNSUBSCRIBE\",\"params\":[],\"id\":9}");
        JsonNode node = objectMapper.readTree(invalidUnsub);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.INVALID_PARAMS);

        String invalidPattern =
                handler.handle(
                        "session-1",
                        "{\"method\":\"UNSUBSCRIBE\",\"params\":[\"invalid\"],\"id\":10}");
        JsonNode patternNode = objectMapper.readTree(invalidPattern);
        assertThat(patternNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);
    }

    @Test
    @DisplayName(
            "Should return UNAUTHORIZED when subscribing to private stream without authentication")
    void shouldReturnUnauthorizedWhenSubscribingToPrivateStreamWithoutAuth() throws Exception {
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":30}";
        String response = handler.handle("session-1", subPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.UNAUTHORIZED);
        assertThat(node.get("error").get("message").asText()).contains("Authentication required");
        assertThat(node.get("id").asLong()).isEqualTo(30L);
    }

    @Test
    @DisplayName("Should authenticate session with valid RS256 signed JWT token")
    void shouldAuthenticateSessionWithValidToken() throws Exception {
        Instant now = Instant.now();
        String validJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-42")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(3600)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String authPayload = "{\"method\":\"AUTH\",\"params\":[\"" + validJwt + "\"],\"id\":31}";
        String response = handler.handle("session-1", authPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("id").asLong()).isEqualTo(31L);
        assertThat(node.has("error")).isFalse();
        assertThat(node.get("result").get("authenticated").asBoolean()).isTrue();
        assertThat(node.get("result").get("userId").asText()).isEqualTo("user-42");
        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();

        // Now subscribing to private stream should succeed
        String subPayload = "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":32}";
        String subResponse = handler.handle("session-1", subPayload);
        JsonNode subNode = objectMapper.readTree(subResponse);
        assertThat(subNode.has("error")).isFalse();
        assertThat(subNode.get("result").isNull()).isTrue();
        assertThat(registry.getSubscriptions("session-1")).contains("account@order");
    }

    @Test
    @DisplayName("Should return UNAUTHORIZED when token type claim is not ACCESS")
    void shouldReturnUnauthorizedWhenTokenTypeNotAccess() throws Exception {
        Instant now = Instant.now();
        String refreshToken =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-42")
                        .claim("type", "REFRESH")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(3600)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String authPayload =
                "{\"method\":\"AUTH\",\"params\":[\"" + refreshToken + "\"],\"id\":35}";
        String response = handler.handle("session-1", authPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.UNAUTHORIZED);
        assertThat(node.get("id").asLong()).isEqualTo(35L);
        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
    }

    @Test
    @DisplayName("Should return UNAUTHORIZED when token signature is forged with untrusted key")
    void shouldReturnUnauthorizedWhenTokenSignatureForged() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair evilKeyPair = kpg.generateKeyPair();

        Instant now = Instant.now();
        String forgedJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("victim-user")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(3600)))
                        .signWith(evilKeyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String authPayload = "{\"method\":\"AUTH\",\"params\":[\"" + forgedJwt + "\"],\"id\":33}";
        String response = handler.handle("session-1", authPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.UNAUTHORIZED);
        assertThat(node.get("id").asLong()).isEqualTo(33L);
        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
    }

    @Test
    @DisplayName("Should return TOKEN_EXPIRED (-32002) when AUTH token is expired")
    void shouldReturnUnauthorizedWhenAuthTokenIsExpired() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        String expiredJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-42")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(past.minusSeconds(3600)))
                        .expiration(Date.from(past))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String invalidPayload =
                "{\"method\":\"AUTH\",\"params\":[\"" + expiredJwt + "\"],\"id\":34}";
        String response = handler.handle("session-1", invalidPayload);

        JsonNode node = objectMapper.readTree(response);
        assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.TOKEN_EXPIRED);
        assertThat(node.get("id").asLong()).isEqualTo(34L);
    }

    @Test
    @DisplayName("Should reject control requests exceeding rate limit (5 msg/s)")
    void shouldRejectRequestsExceedingRateLimit() throws Exception {
        String listPayload = "{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":1}";
        for (int i = 0; i < 5; i++) {
            String resp = handler.handle("session-rate-limit", listPayload);
            JsonNode node = objectMapper.readTree(resp);
            assertThat(node.has("error")).isFalse();
        }

        // 6th message in same second should trigger rate limit error and preserve id
        String rateLimitedResp = handler.handle("session-rate-limit", listPayload);
        JsonNode node = objectMapper.readTree(rateLimitedResp);
        assertThat(node.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.RATE_LIMIT_EXCEEDED);
        assertThat(node.get("error").get("message").asText()).contains("Rate limit exceeded");
        assertThat(node.get("id").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName(
            "Should return parse error for malformed payloads without consuming control message"
                    + " quota")
    void shouldReturnParseErrorForMalformedPayloadsWithoutConsumingQuota() throws Exception {
        String malformedPayload = "{unclosed json...";
        for (int i = 0; i < 6; i++) {
            String resp = handler.handle("session-rate-limit-malformed", malformedPayload);
            JsonNode node = objectMapper.readTree(resp);
            assertThat(node.get("error").get("code").asInt()).isEqualTo(JsonRpcError.PARSE_ERROR);
        }

        // Control message quota remains available
        String controlPayload = "{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":10}";
        String controlResp = handler.handle("session-rate-limit-malformed", controlPayload);
        JsonNode controlNode = objectMapper.readTree(controlResp);
        assertThat(controlNode.has("error")).isFalse();
    }

    @Test
    @DisplayName("Should reject UNSUBSCRIBE requests exceeding rate limit (5 msg/s)")
    void shouldRejectUnsubscribeRequestsExceedingRateLimit() throws Exception {
        registry.registerSession("session-rate-unsub");
        registry.subscribe("session-rate-unsub", List.of("btcusdt@trade"));
        String unsubPayload =
                "{\"method\":\"UNSUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":1}";
        for (int i = 0; i < 5; i++) {
            String resp = handler.handle("session-rate-unsub", unsubPayload);
            JsonNode node = objectMapper.readTree(resp);
            assertThat(node.has("error")).isFalse();
        }

        // 6th UNSUBSCRIBE message must be throttled
        String rateLimitedResp = handler.handle("session-rate-unsub", unsubPayload);
        JsonNode node = objectMapper.readTree(rateLimitedResp);
        assertThat(node.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.RATE_LIMIT_EXCEEDED);
        assertThat(node.get("error").get("message").asText()).contains("Rate limit exceeded");
        assertThat(node.get("id").asLong()).isEqualTo(1L);
    }

    @Test
    @DisplayName(
            "Should throttle unhandled methods exceeding rate limit to prevent flood attacks (ADR"
                    + " 0023)")
    void shouldThrottleUnhandledMethodsExceedingRateLimit() throws Exception {
        String unknownPayload = "{\"method\":\"UNKNOWN\",\"id\":99}";
        for (int i = 0; i < 5; i++) {
            String resp = handler.handle("session-unknown-method", unknownPayload);
            JsonNode node = objectMapper.readTree(resp);
            assertThat(node.get("error").get("code").asInt())
                    .isEqualTo(JsonRpcError.METHOD_NOT_FOUND);
        }

        // 6th unknown method exceeds rate limit and must return -32000 RATE_LIMIT_EXCEEDED
        String throttledResp = handler.handle("session-unknown-method", unknownPayload);
        JsonNode throttledNode = objectMapper.readTree(throttledResp);
        assertThat(throttledNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.RATE_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("Should drop rate-limited notifications without returning error response")
    void shouldDropRateLimitedNotifications() {
        String subNotification = "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\"]}";
        // Send 5 notifications to exhaust limit
        for (int i = 0; i < 5; i++) {
            String resp = handler.handle("session-rate-limit-notification", subNotification);
            assertThat(resp).isNull();
        }

        // 6th notification exceeds rate limit and must return null (dropped) per JSON-RPC 2.0 §4.1
        String rateLimitedResp = handler.handle("session-rate-limit-notification", subNotification);
        assertThat(rateLimitedResp).isNull();
    }

    @Test
    @DisplayName(
            "Should de-authenticate session and purge private streams when subsequent AUTH fails"
                    + " (Zero Trust)")
    void shouldDeauthenticateSessionWhenSubsequentAuthFails() throws Exception {
        // Step 1: Initial successful AUTH
        Instant now = Instant.now();
        String validJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-42")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(3600)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String authSuccess =
                handler.handle(
                        "session-1",
                        "{\"method\":\"AUTH\",\"params\":[\"" + validJwt + "\"],\"id\":50}");
        JsonNode successNode = objectMapper.readTree(authSuccess);
        assertThat(successNode.get("result").get("authenticated").asBoolean()).isTrue();
        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();

        // Subscribe to private stream
        handler.handle(
                "session-1", "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":51}");
        assertThat(registry.getSubscriptions("session-1")).contains("account@order");

        // Step 2: Subsequent AUTH with expired/invalid token
        Instant past = Instant.now().minusSeconds(3600);
        String expiredJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-42")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(past.minusSeconds(3600)))
                        .expiration(Date.from(past))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String authFailed =
                handler.handle(
                        "session-1",
                        "{\"method\":\"AUTH\",\"params\":[\"" + expiredJwt + "\"],\"id\":52}");
        JsonNode failedNode = objectMapper.readTree(authFailed);
        assertThat(failedNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.TOKEN_EXPIRED);

        // Verification: Session MUST be de-authenticated and private streams purged
        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
        assertThat(registry.getSessionUserId("session-1")).isEmpty();
        assertThat(registry.getSubscriptions("session-1")).doesNotContain("account@order");
    }

    @Test
    @DisplayName("Should bypass rate limiting for keepalive PING and PONG frames")
    void shouldBypassRateLimitingForKeepaliveFrames() throws Exception {
        String pingPayload = "{\"method\":\"PING\",\"id\":1}";
        String pongPayload = "{\"method\":\"PONG\"}";

        // Send 10 PINGs in rapid succession -> all must succeed without throttling
        for (int i = 0; i < 10; i++) {
            String resp = handler.handle("session-keepalive-test", pingPayload);
            assertThat(resp).isNotNull();
            JsonNode node = objectMapper.readTree(resp);
            assertThat(node.get("result").asText()).isEqualTo("PONG");
        }

        // Send 10 PONGs in rapid succession -> all return null without error
        for (int i = 0; i < 10; i++) {
            String resp = handler.handle("session-keepalive-test", pongPayload);
            assertThat(resp).isNull();
        }

        // Control message quota remains untouched (first 5 succeed)
        for (int i = 0; i < 5; i++) {
            String controlPayload = "{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":" + (i + 10) + "}";
            String controlResp = handler.handle("session-keepalive-test", controlPayload);
            JsonNode controlNode = objectMapper.readTree(controlResp);
            assertThat(controlNode.has("error")).isFalse();
        }
    }

    @Test
    @DisplayName(
            "Should return expiresAt on valid AUTH, renew same user, and reject cross-user switch")
    void shouldReturnExpiresAtRenewSameUserAndRejectCrossUserSwitch() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant firstExp = now.plusSeconds(900);
        String userAJwt1 =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-A")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(firstExp))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String firstAuth =
                handler.handle(
                        "session-1",
                        "{\"method\":\"AUTH\",\"params\":[\"" + userAJwt1 + "\"],\"id\":100}");
        JsonNode firstNode = objectMapper.readTree(firstAuth);
        assertThat(firstNode.get("result").get("authenticated").asBoolean()).isTrue();
        assertThat(firstNode.get("result").get("userId").asText()).isEqualTo("user-A");
        assertThat(firstNode.get("result").get("expiresAt").asLong())
                .isEqualTo(firstExp.toEpochMilli());

        // Subscribe to private stream
        handler.handle(
                "session-1",
                "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":101}");
        assertThat(registry.getSubscriptions("session-1")).contains("account@order");

        // Re-authenticate same user with extended expiry -> keeps private stream
        Instant renewedExp = now.plusSeconds(1800);
        String userAJwt2 =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-A")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(renewedExp))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();
        String renewAuth =
                handler.handle(
                        "session-1",
                        "{\"method\":\"AUTH\",\"params\":[\"" + userAJwt2 + "\"],\"id\":102}");
        JsonNode renewNode = objectMapper.readTree(renewAuth);
        assertThat(renewNode.get("result").get("expiresAt").asLong())
                .isEqualTo(renewedExp.toEpochMilli());
        assertThat(registry.getSubscriptions("session-1")).contains("account@order");

        // Attempt to switch to User B -> rejected with -32001 and session de-authenticated
        String userBJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-B")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(renewedExp))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();
        String switchResp =
                handler.handle(
                        "session-1",
                        "{\"method\":\"AUTH\",\"params\":[\"" + userBJwt + "\"],\"id\":103}");
        JsonNode switchNode = objectMapper.readTree(switchResp);
        assertThat(switchNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.UNAUTHORIZED);
        assertThat(switchNode.get("error").get("message").asText()).contains("cannot switch user");
        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
        assertThat(registry.getSubscriptions("session-1")).doesNotContain("account@order");
    }

    @Test
    @DisplayName(
            "Should reject AUTH with extra params (-32602) without de-authenticating active"
                    + " session")
    void shouldRejectAuthWithExtraParamsAndPreserveExistingSession() throws Exception {
        Instant now = Instant.now();
        String validJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-42")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        handler.handle(
                "session-1", "{\"method\":\"AUTH\",\"params\":[\"" + validJwt + "\"],\"id\":110}");
        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();

        String malformed =
                handler.handle(
                        "session-1",
                        "{\"method\":\"AUTH\",\"params\":[\""
                                + validJwt
                                + "\",\"extra\"],\"id\":111}");
        JsonNode malformedNode = objectMapper.readTree(malformed);
        assertThat(malformedNode.get("error").get("code").asInt())
                .isEqualTo(JsonRpcError.INVALID_PARAMS);
        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();
    }

    @Test
    @DisplayName("Should process AUTH notification without id silently per JSON-RPC 2.0")
    void shouldProcessAuthNotificationWithoutIdSilently() {
        Instant now = Instant.now();
        String validJwt =
                Jwts.builder()
                        .issuer("crypto-exchange")
                        .subject("user-notify")
                        .claim("type", "ACCESS")
                        .issuedAt(Date.from(now))
                        .expiration(Date.from(now.plusSeconds(900)))
                        .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                        .compact();

        String response =
                handler.handle(
                        "session-1", "{\"method\":\"AUTH\",\"params\":[\"" + validJwt + "\"]}");
        assertThat(response).isNull();
        assertThat(registry.getSessionUserId("session-1")).contains("user-notify");
    }
}
