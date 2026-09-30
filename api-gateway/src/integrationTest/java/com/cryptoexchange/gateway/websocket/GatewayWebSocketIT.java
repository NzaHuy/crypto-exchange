package com.cryptoexchange.gateway.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.websocket.registry.WebSocketSubscriptionRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayWebSocketIT {

    @LocalServerPort private int port;

    @Autowired private WebSocketSubscriptionRegistry subscriptionRegistry;

    private ObjectMapper objectMapper;
    private ReactorNettyWebSocketClient client;
    private URI wsUri;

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

    private static class WsClientSession implements AutoCloseable {
        final BlockingQueue<String> incomingMessages = new LinkedBlockingQueue<>();
        final Sinks.Many<String> outgoingSink = Sinks.many().unicast().onBackpressureBuffer();
        final Disposable subscription;

        WsClientSession(ReactorNettyWebSocketClient client, URI uri) {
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

    @Test
    @DisplayName("Should connect to /ws, send PING, and receive PONG")
    void connectAndPing_shouldReturnPong() throws Exception {
        try (WsClientSession ws = new WsClientSession(client, wsUri)) {
            ws.send("{\"method\":\"PING\",\"id\":1}");

            String response = ws.receive(5);
            assertThat(response).isNotNull();

            JsonNode node = objectMapper.readTree(response);
            assertThat(node.get("result").asText()).isEqualTo("PONG");
            assertThat(node.get("id").asLong()).isEqualTo(1L);
        }
    }

    @Test
    @DisplayName("Should handle full subscription lifecycle: subscribe -> list -> unsubscribe")
    void subscriptionLifecycle_shouldTrackAndModifyActiveStreams() throws Exception {
        try (WsClientSession ws = new WsClientSession(client, wsUri)) {
            // 1. Subscribe
            ws.send(
                    "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\",\"ethusdt@ticker\"],\"id\":2}");

            String subResponse = ws.receive(5);
            assertThat(subResponse).isNotNull();
            JsonNode subNode = objectMapper.readTree(subResponse);
            assertThat(subNode.get("result").isNull()).isTrue();
            assertThat(subNode.get("id").asLong()).isEqualTo(2L);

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
        try (WsClientSession client1 = new WsClientSession(client, wsUri);
                WsClientSession client2 = new WsClientSession(client, wsUri)) {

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
        try (WsClientSession ws = new WsClientSession(client, wsUri)) {
            ws.send("not-valid-json");

            String response = ws.receive(5);
            assertThat(response).isNotNull();

            JsonNode node = objectMapper.readTree(response);
            assertThat(node.get("error").get("code").asInt()).isEqualTo(-32700);
            assertThat(node.get("error").get("message").asText()).contains("Invalid JSON payload");
            assertThat(node.get("id").isNull()).isTrue();
        }
    }

    @Test
    @DisplayName("Should return INVALID_PARAMS error when stream syntax does not match pattern")
    void invalidStreamPattern_shouldReturnInvalidParamsError() throws Exception {
        try (WsClientSession ws = new WsClientSession(client, wsUri)) {
            ws.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"INVALID_STREAM\"],\"id\":99}");

            String response = ws.receive(5);
            assertThat(response).isNotNull();

            JsonNode node = objectMapper.readTree(response);
            assertThat(node.get("error").get("code").asInt()).isEqualTo(-32602);
            assertThat(node.get("error").get("message").asText()).contains("Invalid stream format");
            assertThat(node.get("id").asLong()).isEqualTo(99L);
        }
    }
}
