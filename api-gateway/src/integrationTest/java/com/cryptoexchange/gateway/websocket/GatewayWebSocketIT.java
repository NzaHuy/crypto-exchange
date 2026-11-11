package com.cryptoexchange.gateway.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayWebSocketIT {

    private static KeyPair testKeyPair;

    @LocalServerPort private int port;

    @Autowired private WebSocketSubscriptionRegistry subscriptionRegistry;

    private ObjectMapper objectMapper;
    private ReactorNettyWebSocketClient client;
    private URI wsUri;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        testKeyPair = kpg.generateKeyPair();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
    }

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        client = new ReactorNettyWebSocketClient();
        wsUri = URI.create("ws://localhost:" + port + "/ws");
    }

    @AfterEach
    void tearDown() {
        // Allow in-flight connections to terminate and clean up
    }

    @Test
    @DisplayName("Should connect to /ws, send PING, and receive PONG with jsonrpc 2.0")
    void connectAndPing_shouldReturnPong() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            ws.send("{\"method\":\"PING\",\"id\":1}");

            String response = ws.receive(5);
            assertThat(response).isNotNull();

            JsonNode node = objectMapper.readTree(response);
            assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
            assertThat(node.get("result").asText()).isEqualTo("PONG");
            assertThat(node.get("id").asLong()).isEqualTo(1L);

            // Send keepalive PONG from client -> server should not reply
            ws.send("{\"method\":\"PONG\",\"id\":2}");
            String pongResp = ws.receive(1);
            assertThat(pongResp).isNull();

            // Send PING notification without id per JSON-RPC 2.0 §4.1 -> server must not reply
            ws.send("{\"method\":\"PING\"}");
            String pingNotificationResp = ws.receive(1);
            assertThat(pingNotificationResp).isNull();
        }
    }

    @Test
    @DisplayName("Should handle full subscription lifecycle: subscribe -> list -> unsubscribe")
    void subscriptionLifecycle_shouldTrackAndModifyActiveStreams() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            // 1. Subscribe
            ws.send(
                    "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\",\"ethusdt@ticker\"],\"id\":2}");

            String subResponse = ws.receive(5);
            assertThat(subResponse).isNotNull();
            JsonNode subNode = objectMapper.readTree(subResponse);
            assertThat(subNode.get("jsonrpc").asText()).isEqualTo("2.0");
            assertThat(subNode.get("result").isNull()).isTrue();
            assertThat(subNode.get("id").asLong()).isEqualTo(2L);

            // Verify message delivery works for subscribed stream
            subscriptionRegistry.broadcast("btcusdt@trade", Map.of("price", "60000.5"));
            String tradeMsg = ws.receive(5);
            assertThat(tradeMsg).isNotNull();
            JsonNode tradeNode = objectMapper.readTree(tradeMsg);
            assertThat(tradeNode.get("stream").asText()).isEqualTo("btcusdt@trade");

            // 2. List Subscriptions
            ws.send("{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":3}");

            String listResponse = ws.receive(5);
            assertThat(listResponse).isNotNull();
            JsonNode listNode = objectMapper.readTree(listResponse);
            assertThat(listNode.get("id").asLong()).isEqualTo(3L);
            assertThat(listNode.get("result").isArray()).isTrue();
            assertThat(listNode.get("result").get(0).asText()).isEqualTo("btcusdt@trade");
            assertThat(listNode.get("result").get(1).asText()).isEqualTo("ethusdt@ticker");

            // 3. Unsubscribe from btcusdt@trade
            ws.send("{\"method\":\"UNSUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":4}");

            String unsubResponse = ws.receive(5);
            assertThat(unsubResponse).isNotNull();
            JsonNode unsubNode = objectMapper.readTree(unsubResponse);
            assertThat(unsubNode.get("result").isNull()).isTrue();
            assertThat(unsubNode.get("id").asLong()).isEqualTo(4L);

            // Verify message delivery halts for unsubscribed stream
            subscriptionRegistry.broadcast("btcusdt@trade", Map.of("price", "61000.0"));
            String haltedMsg = ws.receive(1);
            assertThat(haltedMsg).isNull();

            // 4. Verify remaining subscription
            ws.send("{\"method\":\"LIST_SUBSCRIPTIONS\",\"id\":5}");

            String verifyResponse = ws.receive(5);
            assertThat(verifyResponse).isNotNull();
            JsonNode verifyNode = objectMapper.readTree(verifyResponse);
            assertThat(verifyNode.get("result").size()).isEqualTo(1);
            assertThat(verifyNode.get("result").get(0).asText()).isEqualTo("ethusdt@ticker");
        }
    }

    @Test
    @DisplayName(
            "Should broadcast stream messages in {stream, data} wrapper only to subscribed clients")
    void broadcast_shouldDeliverMessageInWrapperFormatOnlyToSubscribedClients() throws Exception {
        try (TestWebSocketClientSession client1 = new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession client2 =
                        new TestWebSocketClientSession(client, wsUri)) {

            // Client 1 subscribes to btcusdt@trade
            client1.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":10}");
            String ack1 = client1.receive(5);
            assertThat(ack1).isNotNull();

            // Client 2 subscribes to solusdt@trade
            client2.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"solusdt@trade\"],\"id\":20}");
            String ack2 = client2.receive(5);
            assertThat(ack2).isNotNull();

            // Server broadcasts btcusdt@trade event
            subscriptionRegistry.broadcast(
                    "btcusdt@trade", Map.of("p", "65000.00", "q", "0.25", "t", 1700000000L));

            // Client 1 should receive the broadcast in {stream, data} wrapper
            String broadcastReceived = client1.receive(5);
            assertThat(broadcastReceived).isNotNull();

            JsonNode broadcastNode = objectMapper.readTree(broadcastReceived);
            assertThat(broadcastNode.get("stream").asText()).isEqualTo("btcusdt@trade");
            assertThat(broadcastNode.get("data").get("p").asText()).isEqualTo("65000.00");
            assertThat(broadcastNode.get("data").get("q").asText()).isEqualTo("0.25");

            // Client 2 should NOT receive any broadcast
            String client2Received = client2.receive(1);
            assertThat(client2Received).isNull();
        }
    }

    @Test
    @DisplayName("Should return standard JSON-RPC 2.0 error for malformed JSON")
    void malformedJson_shouldReturnParseError() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            ws.send("not-valid-json");

            String response = ws.receive(5);
            assertThat(response).isNotNull();

            JsonNode node = objectMapper.readTree(response);
            assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
            assertThat(node.get("error").get("code").asInt()).isEqualTo(-32700);
            assertThat(node.get("error").get("message").asText()).contains("Invalid JSON payload");
            assertThat(node.get("id").isNull()).isTrue();
        }
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS error when stream syntax does not match pattern")
    void invalidStreamPattern_shouldReturnInvalidParamsError() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            ws.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"INVALID_STREAM\"],\"id\":99}");

            String response = ws.receive(5);
            assertThat(response).isNotNull();

            JsonNode node = objectMapper.readTree(response);
            assertThat(node.get("error").get("code").asInt()).isEqualTo(-32602);
            assertThat(node.get("error").get("message").asText()).contains("Invalid stream format");
            assertThat(node.get("id").asLong()).isEqualTo(99L);
        }
    }

    @Test
    @DisplayName(
            "Should enforce RS256 signature verification for AUTH, and deliver private broadcast")
    void authAndPrivateStream_shouldEnforceAuthAndDeliverPrivateBroadcast() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            // 1. Try to subscribe to private stream before AUTH -> should return UNAUTHORIZED
            // (-32001)
            ws.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":40}");
            String unauthResponse = ws.receive(5);
            assertThat(unauthResponse).isNotNull();
            JsonNode unauthNode = objectMapper.readTree(unauthResponse);
            assertThat(unauthNode.get("error").get("code").asInt()).isEqualTo(-32001);
            assertThat(unauthNode.get("error").get("message").asText())
                    .contains("Authentication required");
            assertThat(unauthNode.get("id").asLong()).isEqualTo(40L);

            // 2. Try sending forged token signed with untrusted key -> should be rejected
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair evilKeyPair = kpg.generateKeyPair();
            Instant now = Instant.now();
            String forgedJwt =
                    Jwts.builder()
                            .issuer("crypto-exchange")
                            .subject("it-user-123")
                            .claim("type", "ACCESS")
                            .issuedAt(Date.from(now))
                            .expiration(Date.from(now.plusSeconds(3600)))
                            .signWith(evilKeyPair.getPrivate(), Jwts.SIG.RS256)
                            .compact();

            ws.send("{\"method\":\"AUTH\",\"params\":[\"" + forgedJwt + "\"],\"id\":41}");
            String forgedResponse = ws.receive(5);
            assertThat(forgedResponse).isNotNull();
            JsonNode forgedNode = objectMapper.readTree(forgedResponse);
            assertThat(forgedNode.get("error").get("code").asInt()).isEqualTo(-32001);

            // 3. Send valid RS256 token signed with trusted private key
            String validUserId = UUID.randomUUID().toString();
            String validJwt =
                    Jwts.builder()
                            .issuer("crypto-exchange")
                            .subject(validUserId)
                            .claim("role", "ROLE_USER")
                            .claim("type", "ACCESS")
                            .issuedAt(Date.from(now))
                            .expiration(Date.from(now.plusSeconds(3600)))
                            .signWith(testKeyPair.getPrivate(), Jwts.SIG.RS256)
                            .compact();

            ws.send("{\"method\":\"AUTH\",\"params\":[\"" + validJwt + "\"],\"id\":42}");
            String authResponse = ws.receive(5);
            assertThat(authResponse).isNotNull();
            JsonNode authNode = objectMapper.readTree(authResponse);
            assertThat(authNode.has("error")).isFalse();
            assertThat(authNode.get("result").get("authenticated").asBoolean()).isTrue();
            assertThat(authNode.get("result").get("userId").asText()).isEqualTo(validUserId);

            // 4. Now subscribe to private stream -> should succeed
            ws.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\"],\"id\":43}");
            String subResponse = ws.receive(5);
            assertThat(subResponse).isNotNull();
            JsonNode subNode = objectMapper.readTree(subResponse);
            assertThat(subNode.has("error")).isFalse();
            assertThat(subNode.get("result").isNull()).isTrue();

            // 5. Server broadcasts private user data
            subscriptionRegistry.broadcastUser(
                    validUserId,
                    "account@order",
                    Map.of("orderId", "order-999", "status", "FILLED"));

            String broadcastReceived = ws.receive(5);
            assertThat(broadcastReceived).isNotNull();
            JsonNode broadcastNode = objectMapper.readTree(broadcastReceived);
            assertThat(broadcastNode.get("stream").asText()).isEqualTo("account@order");
            assertThat(broadcastNode.get("data").get("orderId").asText()).isEqualTo("order-999");
            assertThat(broadcastNode.get("data").get("status").asText()).isEqualTo("FILLED");

            // 6. Zero-trust: Re-authenticating with invalid token de-authenticates session
            ws.send("{\"method\":\"AUTH\",\"params\":[\"" + forgedJwt + "\"],\"id\":44}");
            String reauthFailResp = ws.receive(5);
            assertThat(reauthFailResp).isNotNull();
            JsonNode reauthFailNode = objectMapper.readTree(reauthFailResp);
            assertThat(reauthFailNode.get("error").get("code").asInt()).isEqualTo(-32001);

            // Subsequent user broadcast must not reach client anymore
            subscriptionRegistry.broadcastUser(
                    "it-user-123",
                    "account@order",
                    Map.of("orderId", "order-1000", "status", "REJECTED"));
            String unreceivedMsg = ws.receive(1);
            assertThat(unreceivedMsg).isNull();
        }
    }

    @Test
    @DisplayName(
            "Should throttle excessive SUBSCRIBE messages (5/sec), preserve connection, and"
                    + " deliver trade data")
    void rateLimiting_send10SubscribesIn1Second_shouldThrottleAndPreserveConnectionAndDataStream()
            throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            // 1. Send 10 SUBSCRIBE messages in rapid succession (within 1 second)
            for (int i = 1; i <= 10; i++) {
                String sub =
                        "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":"
                                + i
                                + "}";
                ws.send(sub);
            }

            // 2. Receive first 5 responses: must be successful (result: null, error: absent)
            for (int i = 1; i <= 5; i++) {
                String resp = ws.receive(5);
                assertThat(resp).isNotNull();
                JsonNode node = objectMapper.readTree(resp);
                assertThat(node.get("jsonrpc").asText()).isEqualTo("2.0");
                assertThat(node.has("error")).isFalse();
                assertThat(node.get("id").asInt()).isEqualTo(i);
            }

            // 3. Receive next 5 responses: must be throttled with code -32000
            for (int i = 6; i <= 10; i++) {
                String throttledResp = ws.receive(5);
                assertThat(throttledResp).isNotNull();
                JsonNode throttledNode = objectMapper.readTree(throttledResp);
                assertThat(throttledNode.get("jsonrpc").asText()).isEqualTo("2.0");
                assertThat(throttledNode.get("error").get("code").asInt()).isEqualTo(-32000);
                assertThat(throttledNode.get("error").get("message").asText())
                        .contains("Rate limit exceeded");
                assertThat(throttledNode.get("id").asInt()).isEqualTo(i);
            }

            // 4. Verify trade/ticker data messages are NOT rate limited:
            // Broadcast market data while throttled -> client must receive data frame
            subscriptionRegistry.broadcast(
                    "btcusdt@trade", Map.of("p", "67000.00", "q", "1.23", "t", 1700000001L));
            String tradeMsg = ws.receive(5);
            assertThat(tradeMsg).isNotNull();
            JsonNode tradeNode = objectMapper.readTree(tradeMsg);
            assertThat(tradeNode.get("stream").asText()).isEqualTo("btcusdt@trade");
            assertThat(tradeNode.get("data").get("p").asText()).isEqualTo("67000.00");

            // 5. Verify keepalive PING is not throttled and connection remains active
            ws.send("{\"method\":\"PING\",\"id\":99}");
            String pingResp = ws.receive(5);
            assertThat(pingResp).isNotNull();
            JsonNode pingNode = objectMapper.readTree(pingResp);
            assertThat(pingNode.get("result").asText()).isEqualTo("PONG");
            assertThat(pingNode.get("id").asInt()).isEqualTo(99);

            // 6. Wait for sliding window (1.1s) and verify client can subscribe again
            Thread.sleep(1100);
            ws.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"ethusdt@trade\"],\"id\":11}");
            String recoveredResp = ws.receive(5);
            assertThat(recoveredResp).isNotNull();
            JsonNode recoveredNode = objectMapper.readTree(recoveredResp);
            assertThat(recoveredNode.has("error")).isFalse();
            assertThat(recoveredNode.get("id").asInt()).isEqualTo(11);
        }
    }
}
