package com.cryptoexchange.gateway.websocket.registry;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Sinks;

class WebSocketSubscriptionRegistryTest {

    private ObjectMapper objectMapper;
    private WebSocketSubscriptionRegistry registry;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        registry = new DefaultWebSocketSubscriptionRegistry(objectMapper);
    }

    @Test
    @DisplayName("Should register and unregister sessions cleanly")
    void shouldRegisterAndUnregisterSession() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        assertThat(registry.isSessionRegistered("session-1")).isTrue();
        assertThat(registry.getActiveSessionCount()).isEqualTo(1);

        registry.unregisterSession("session-1");
        assertThat(registry.isSessionRegistered("session-1")).isFalse();
        assertThat(registry.getActiveSessionCount()).isZero();
    }

    @Test
    @DisplayName("Should return false when subscribing with unregistered session")
    void shouldReturnFalseForUnregisteredSession() {
        boolean result = registry.subscribe("unknown-session", List.of("btcusdt@trade"));
        assertThat(result).isFalse();

        // Unsubscribe should not throw
        registry.unsubscribe("unknown-session", List.of("btcusdt@trade"));
        assertThat(registry.getSubscriptions("unknown-session")).isEmpty();
    }

    @Test
    @DisplayName("Should subscribe and track active streams idempotently")
    void shouldSubscribeIdempotently() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        boolean success1 =
                registry.subscribe("session-1", List.of("btcusdt@trade", "btcusdt@ticker"));
        assertThat(success1).isTrue();

        // Subscribe to duplicate stream
        boolean success2 =
                registry.subscribe("session-1", List.of("btcusdt@trade", "ethusdt@trade"));
        assertThat(success2).isTrue();

        List<String> subscriptions = registry.getSubscriptions("session-1");
        assertThat(subscriptions)
                .containsExactly("btcusdt@ticker", "btcusdt@trade", "ethusdt@trade");
    }

    @Test
    @DisplayName("Should enforce maximum subscription limit per session")
    void shouldEnforceMaxSubscriptionLimit() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        List<String> streams = new ArrayList<>();
        for (int i = 0; i < WebSocketSubscriptionRegistry.MAX_SUBSCRIPTIONS_PER_CONNECTION; i++) {
            streams.add("sym" + i + "@trade");
        }
        boolean subInitial = registry.subscribe("session-1", streams);
        assertThat(subInitial).isTrue();
        assertThat(registry.getSubscriptions("session-1")).hasSize(50);

        // Attempt to add one more
        boolean subExtra = registry.subscribe("session-1", List.of("overflow@trade"));
        assertThat(subExtra).isFalse();
        assertThat(registry.getSubscriptions("session-1")).hasSize(50);
    }

    @Test
    @DisplayName("Should unsubscribe streams idempotently")
    void shouldUnsubscribeIdempotently() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        registry.subscribe("session-1", List.of("btcusdt@trade", "btcusdt@ticker"));
        registry.unsubscribe("session-1", List.of("btcusdt@ticker", "nonexistent@trade"));

        List<String> subscriptions = registry.getSubscriptions("session-1");
        assertThat(subscriptions).containsExactly("btcusdt@trade");
    }

    @Test
    @DisplayName("Should broadcast stream data only to subscribed sessions in wrapper format")
    void shouldBroadcastOnlyToSubscribedSessions() {
        Sinks.Many<String> sink1 = Sinks.many().multicast().onBackpressureBuffer(512, false);
        Sinks.Many<String> sink2 = Sinks.many().multicast().onBackpressureBuffer(512, false);

        List<String> receivedMessages1 = new ArrayList<>();
        List<String> receivedMessages2 = new ArrayList<>();

        sink1.asFlux().subscribe(receivedMessages1::add);
        sink2.asFlux().subscribe(receivedMessages2::add);

        registry.registerSession("session-1", sink1);
        registry.registerSession("session-2", sink2);

        registry.subscribe("session-1", List.of("btcusdt@trade"));
        registry.subscribe("session-2", List.of("ethusdt@trade"));

        registry.broadcast("btcusdt@trade", Map.of("price", "65000", "qty", "1.5"));

        assertThat(receivedMessages1).hasSize(1);
        assertThat(receivedMessages1.getFirst())
                .contains("\"stream\":\"btcusdt@trade\"")
                .contains("\"price\":\"65000\"");

        assertThat(receivedMessages2).isEmpty();

        // Broadcast to empty stream should not fail
        registry.broadcast("empty@trade", Map.of());
    }

    @Test
    @DisplayName("Should send direct message to session")
    void shouldSendDirectMessageToSession() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        registry.registerSession("session-1", sink);
        registry.sendToSession("session-1", "direct-msg");
        assertThat(received).containsExactly("direct-msg");

        // Send to non-existent session does not throw
        registry.sendToSession("unknown", "direct-msg");
    }

    @Test
    @DisplayName("Should disconnect slow consumer when buffer overflows")
    void shouldDisconnectSlowConsumerOnOverflow() {
        Sinks.Many<String> slowSink = Sinks.many().multicast().onBackpressureBuffer(1, false);
        slowSink.asFlux()
                .subscribe(
                        new reactor.core.publisher.BaseSubscriber<>() {
                            @Override
                            protected void hookOnSubscribe(
                                    org.reactivestreams.Subscription subscription) {
                                // Request 0 items to simulate an unresponsive consumer
                            }
                        });

        registry.registerSession("slow-session", slowSink);
        registry.subscribe("slow-session", List.of("high-vol@trade"));

        // Fill buffer (capacity 1)
        registry.broadcast("high-vol@trade", "msg-1");
        // Overflow buffer
        registry.broadcast("high-vol@trade", "msg-2");

        // Slow consumer should be unregistered automatically
        assertThat(registry.isSessionRegistered("slow-session")).isFalse();
    }

    @Test
    @DisplayName("Should clean up stream mappings on session unregister")
    void shouldCleanUpStreamMappingsOnUnregister() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);
        registry.subscribe("session-1", List.of("btcusdt@trade"));

        registry.unregisterSession("session-1");

        // Broadcast to stream should not fail and should do nothing
        registry.broadcast("btcusdt@trade", Map.of("price", "65000"));
        assertThat(registry.getSubscriptions("session-1")).isEmpty();
    }
}
