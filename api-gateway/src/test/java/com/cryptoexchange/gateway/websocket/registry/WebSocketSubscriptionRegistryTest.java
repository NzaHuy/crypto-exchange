package com.cryptoexchange.gateway.websocket.registry;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.websocket.config.GatewayWebSocketProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Subscription;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Sinks;

class WebSocketSubscriptionRegistryTest {

    private static final Instant FUTURE_EXPIRY = Instant.now().plusSeconds(3600);

    private ObjectMapper objectMapper;
    private WebSocketSubscriptionRegistry registry;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        registry =
                new DefaultWebSocketSubscriptionRegistry(
                        objectMapper, GatewayWebSocketProperties.DEFAULT, Clock.systemUTC());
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
    @DisplayName("Should return SESSION_NOT_FOUND when subscribing with unregistered session")
    void shouldReturnFalseForUnregisteredSession() {
        SubscriptionResult result = registry.subscribe("unknown-session", List.of("btcusdt@trade"));
        assertThat(result).isEqualTo(SubscriptionResult.SESSION_NOT_FOUND);

        // Unsubscribe should return SESSION_NOT_FOUND and not throw
        UnsubscribeResult unsubResult =
                registry.unsubscribe("unknown-session", List.of("btcusdt@trade"));
        assertThat(unsubResult).isEqualTo(UnsubscribeResult.SESSION_NOT_FOUND);
        assertThat(registry.getSubscriptions("unknown-session")).isEmpty();
    }

    @Test
    @DisplayName("Should subscribe and track active streams idempotently")
    void shouldSubscribeIdempotently() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        SubscriptionResult success1 =
                registry.subscribe("session-1", List.of("btcusdt@trade", "btcusdt@ticker"));
        assertThat(success1).isEqualTo(SubscriptionResult.SUCCESS);

        // Subscribe to duplicate stream
        SubscriptionResult success2 =
                registry.subscribe("session-1", List.of("btcusdt@trade", "ethusdt@trade"));
        assertThat(success2).isEqualTo(SubscriptionResult.SUCCESS);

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
        for (int i = 0; i < GatewayWebSocketProperties.DEFAULT_MAX_SUBSCRIPTIONS; i++) {
            streams.add("sym" + i + "@trade");
        }
        SubscriptionResult subInitial = registry.subscribe("session-1", streams);
        assertThat(subInitial).isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(registry.getSubscriptions("session-1")).hasSize(50);

        // Attempt to add one more
        SubscriptionResult subExtra = registry.subscribe("session-1", List.of("overflow@trade"));
        assertThat(subExtra).isEqualTo(SubscriptionResult.LIMIT_EXCEEDED);
        assertThat(registry.getSubscriptions("session-1")).hasSize(50);
    }

    @Test
    @DisplayName("Should unsubscribe streams idempotently")
    void shouldUnsubscribeIdempotently() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        registry.subscribe("session-1", List.of("btcusdt@trade", "btcusdt@ticker"));
        UnsubscribeResult result =
                registry.unsubscribe("session-1", List.of("btcusdt@ticker", "nonexistent@trade"));
        assertThat(result).isEqualTo(UnsubscribeResult.SUCCESS);

        List<String> subscriptions = registry.getSubscriptions("session-1");
        assertThat(subscriptions).containsExactly("btcusdt@trade");
    }

    @Test
    @DisplayName("Should reject invalid stream format")
    void shouldRejectInvalidStreamFormat() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        SubscriptionResult result1 = registry.subscribe("session-1", List.of("invalid_stream"));
        SubscriptionResult result2 =
                registry.subscribe("session-1", List.of("btcusdt@unsupported"));
        SubscriptionResult result3 = registry.subscribe("session-1", List.of(""));

        assertThat(result1).isEqualTo(SubscriptionResult.INVALID_STREAM);
        assertThat(result2).isEqualTo(SubscriptionResult.INVALID_STREAM);
        assertThat(result3).isEqualTo(SubscriptionResult.INVALID_STREAM);
        assertThat(registry.getSubscriptions("session-1")).isEmpty();
    }

    @Test
    @DisplayName("Should accept ADR 0008 Binance depth and speed interval streams")
    void shouldAcceptBinanceDepthAndSpeedIntervalStreams() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        SubscriptionResult success =
                registry.subscribe(
                        "session-1",
                        List.of(
                                "btcusdt@depth",
                                "btcusdt@depth20",
                                "btcusdt@depth20@100ms",
                                "btcusdt@depth@100ms",
                                "ethusdt@kline_1m"));
        assertThat(success).isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactly(
                        "btcusdt@depth",
                        "btcusdt@depth20",
                        "btcusdt@depth20@100ms",
                        "btcusdt@depth@100ms",
                        "ethusdt@kline_1m");
    }

    @Test
    @DisplayName("Should normalize stream names case-insensitively and trimmed")
    void shouldNormalizeStreamNamesCaseInsensitively() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        SubscriptionResult success =
                registry.subscribe("session-1", List.of("  BTCUSDT@TRADE  ", "BTC_USDT@TICKER "));
        assertThat(success).isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactly("btc_usdt@ticker", "btcusdt@trade");

        // Broadcast using different case should reach subscriber
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        registry.broadcast("BTCUSDT@trade", Map.of("p", "65000"));
        assertThat(received).hasSize(1);
        assertThat(received.getFirst()).contains("\"stream\":\"btcusdt@trade\"");
    }

    @Test
    @DisplayName("Should deduplicate batch streams without overcounting maximum limit")
    void shouldDeduplicateBatchStreamsWithoutOvercountingMaxLimit() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        List<String> initialStreams = new ArrayList<>();
        for (int i = 0; i < 49; i++) {
            initialStreams.add("sym" + i + "@trade");
        }
        assertThat(registry.subscribe("session-1", initialStreams))
                .isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(registry.getSubscriptions("session-1")).hasSize(49);

        // Batch contains duplicates of the 50th stream
        SubscriptionResult result =
                registry.subscribe(
                        "session-1", List.of("final@trade", "FINAL@trade", "final@trade"));
        assertThat(result).isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(registry.getSubscriptions("session-1")).hasSize(50);
        assertThat(registry.getSubscriptions("session-1")).contains("final@trade");
    }

    @Test
    @DisplayName("Should clean up old state when re-registering an existing session")
    void shouldCleanUpOldStateOnSessionReregister() {
        Sinks.Many<String> sink1 = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink1);
        registry.subscribe("session-1", List.of("btcusdt@trade"));

        Sinks.Many<String> sink2 = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received1 = new ArrayList<>();
        List<String> received2 = new ArrayList<>();
        sink1.asFlux().subscribe(received1::add);
        sink2.asFlux().subscribe(received2::add);

        // Re-register session-1 with sink2
        registry.registerSession("session-1", sink2);
        assertThat(registry.getSubscriptions("session-1")).isEmpty();

        // Broadcast to old stream should not reach either
        registry.broadcast("btcusdt@trade", Map.of("price", "60000"));
        assertThat(received1).isEmpty();
        assertThat(received2).isEmpty();
    }

    @Test
    @DisplayName(
            "Should reject cross-user re-authentication, de-authenticate, and purge private"
                    + " streams")
    void shouldCleanUpPreviousUserMappingOnSessionReauthentication() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        registry.registerSession("session-1", sink);
        assertThat(registry.authenticateSession("session-1", "user-1", FUTURE_EXPIRY))
                .isEqualTo(AuthSessionResult.AUTHENTICATED);
        registry.subscribe("session-1", List.of("account@order"));

        // Attempt to re-authenticate session-1 to user-2 -> forbidden
        assertThat(registry.authenticateSession("session-1", "user-2", FUTURE_EXPIRY))
                .isEqualTo(AuthSessionResult.USER_MISMATCH);
        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
        assertThat(registry.getSessionUserId("session-1")).isEmpty();

        // Broadcast to old user-1 or user-2 should not be delivered
        registry.broadcastUser("user-1", "account@order", Map.of("orderId", "1"));
        registry.broadcastUser("user-2", "account@order", Map.of("orderId", "2"));
        assertThat(received).isEmpty();

        // Private stream subscriptions are purged
        assertThat(registry.getSubscriptions("session-1")).doesNotContain("account@order");
    }

    @Test
    @DisplayName("Should broadcast concurrently without dropping messages")
    void shouldBroadcastConcurrentlyWithoutDroppingMessages() throws InterruptedException {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(1024, false);
        AtomicInteger count = new AtomicInteger();
        sink.asFlux().subscribe(msg -> count.incrementAndGet());

        registry.registerSession("session-1", sink);
        registry.subscribe("session-1", List.of("btcusdt@trade"));

        int threadCount = 8;
        int messagesPerThread = 50;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executor.submit(
                    () -> {
                        try {
                            for (int j = 0; j < messagesPerThread; j++) {
                                registry.broadcast(
                                        "btcusdt@trade", Map.of("t", threadId, "seq", j));
                            }
                        } finally {
                            latch.countDown();
                        }
                    });
        }

        boolean finished = latch.await(5, TimeUnit.SECONDS);
        executor.shutdown();
        assertThat(finished).isTrue();
        assertThat(count.get()).isEqualTo(threadCount * messagesPerThread);
    }

    @Test
    @DisplayName("Should reject private stream subscription when session is not authenticated")
    void shouldRejectPrivateStreamWhenUnauthenticated() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        SubscriptionResult result = registry.subscribe("session-1", List.of("account@order"));
        assertThat(result).isEqualTo(SubscriptionResult.UNAUTHORIZED);
        assertThat(registry.getSubscriptions("session-1")).isEmpty();
    }

    @Test
    @DisplayName(
            "Should reject mixed subscription atomically if any private stream is unauthenticated")
    void shouldRejectMixedBatchAtomicallyWhenUnauthenticated() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        SubscriptionResult result =
                registry.subscribe("session-1", List.of("btcusdt@trade", "account@order"));
        assertThat(result).isEqualTo(SubscriptionResult.UNAUTHORIZED);
        assertThat(registry.getSubscriptions("session-1")).isEmpty();
    }

    @Test
    @DisplayName("Should allow private stream when authenticated and broadcast only to that user")
    void shouldAllowPrivateStreamWhenAuthenticatedAndBroadcastOnlyToUser() {
        Sinks.Many<String> sink1 = Sinks.many().multicast().onBackpressureBuffer(512, false);
        Sinks.Many<String> sink2 = Sinks.many().multicast().onBackpressureBuffer(512, false);

        List<String> receivedUser1 = new ArrayList<>();
        List<String> receivedUser2 = new ArrayList<>();
        sink1.asFlux().subscribe(receivedUser1::add);
        sink2.asFlux().subscribe(receivedUser2::add);

        registry.registerSession("session-1", sink1);
        registry.registerSession("session-2", sink2);

        registry.authenticateSession("session-1", "user-100", FUTURE_EXPIRY);
        registry.authenticateSession("session-2", "user-200", FUTURE_EXPIRY);

        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();
        assertThat(registry.getSessionUserId("session-1")).contains("user-100");

        SubscriptionResult subUser1 = registry.subscribe("session-1", List.of("account@order"));
        SubscriptionResult subUser2 = registry.subscribe("session-2", List.of("account@order"));
        assertThat(subUser1).isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(subUser2).isEqualTo(SubscriptionResult.SUCCESS);

        registry.broadcastUser(
                "user-100", "account@order", Map.of("orderId", "ord-1", "status", "FILLED"));

        assertThat(receivedUser1).hasSize(1);
        assertThat(receivedUser1.getFirst())
                .contains("\"stream\":\"account@order\"")
                .contains("\"orderId\":\"ord-1\"")
                .contains("\"status\":\"FILLED\"");

        assertThat(receivedUser2).isEmpty();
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
    @DisplayName("Should disconnect slow consumer when buffer overflows")
    void shouldDisconnectSlowConsumerOnOverflow() {
        Sinks.Many<String> slowSink = Sinks.many().multicast().onBackpressureBuffer(1, false);
        slowSink.asFlux()
                .subscribe(
                        new BaseSubscriber<>() {
                            @Override
                            protected void hookOnSubscribe(Subscription subscription) {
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
    @DisplayName("Should clean up stream mappings and user authentication on session unregister")
    void shouldCleanUpStreamMappingsOnUnregister() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);
        registry.authenticateSession("session-1", "user-100", FUTURE_EXPIRY);
        registry.subscribe("session-1", List.of("btcusdt@trade", "account@order"));

        registry.unregisterSession("session-1");

        // Broadcast to stream should not fail and should do nothing
        registry.broadcast("btcusdt@trade", Map.of("price", "65000"));
        assertThat(registry.getSubscriptions("session-1")).isEmpty();
        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
    }

    @Test
    @DisplayName(
            "Should refuse global broadcast for private streams and never leak to other sessions")
    void shouldNotBroadcastPrivateStreamGlobally() {
        Sinks.Many<String> sink1 = Sinks.many().multicast().onBackpressureBuffer(512, false);
        Sinks.Many<String> sink2 = Sinks.many().multicast().onBackpressureBuffer(512, false);

        List<String> received1 = new ArrayList<>();
        List<String> received2 = new ArrayList<>();
        sink1.asFlux().subscribe(received1::add);
        sink2.asFlux().subscribe(received2::add);

        registry.registerSession("session-1", sink1);
        registry.registerSession("session-2", sink2);
        registry.authenticateSession("session-1", "user-1", FUTURE_EXPIRY);
        registry.authenticateSession("session-2", "user-2", FUTURE_EXPIRY);

        registry.subscribe("session-1", List.of("account@order"));
        registry.subscribe("session-2", List.of("account@order"));

        // Global broadcast to private stream MUST be refused and never delivered
        registry.broadcast("account@order", Map.of("orderId", "secret-order-1", "user", "user-1"));
        assertThat(received1).isEmpty();
        assertThat(received2).isEmpty();

        // User-specific broadcast delivers only to target user
        registry.broadcastUser("user-1", "account@order", Map.of("orderId", "user-1-order"));
        assertThat(received1).hasSize(1);
        assertThat(received1.getFirst()).contains("\"orderId\":\"user-1-order\"");
        assertThat(received2).isEmpty();
    }

    @Test
    @DisplayName("Should serialize pre-formatted raw JSON string without double-escaping quotes")
    void shouldSerializeRawJsonStringWithoutDoubleEscaping() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        registry.registerSession("session-1", sink);
        registry.subscribe("session-1", List.of("btcusdt@trade"));

        String rawJson = "{\"price\":\"65000.50\",\"quantity\":\"1.25\"}";
        registry.broadcast("btcusdt@trade", rawJson);

        assertThat(received).hasSize(1);
        String message = received.getFirst();
        // Verifies raw JSON object embedding: "data":{"price":"65000.50","quantity":"1.25"}
        // and NOT double-escaped: "data":"{\"price\"..."
        assertThat(message)
                .contains("\"data\":{\"price\":\"65000.50\",\"quantity\":\"1.25\"}")
                .doesNotContain("\"data\":\"{\\\"price\\\"");
    }

    @Test
    @DisplayName("Should create session sink using configured buffer capacity")
    void shouldCreateSessionSinkUsingConfiguredBufferCapacity() {
        Sinks.Many<String> sink = registry.registerSession("session-auto");
        assertThat(sink).isNotNull();
        assertThat(registry.isSessionRegistered("session-auto")).isTrue();
        assertThat(registry.getActiveSessionCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Should handle concurrent unregister and subscribe without orphan session leak")
    void shouldHandleConcurrentUnregisterAndSubscribeWithoutOrphanSessionLeak()
            throws InterruptedException {
        int iterations = 100;
        ExecutorService executor = Executors.newFixedThreadPool(4);
        CountDownLatch latch = new CountDownLatch(iterations);

        for (int i = 0; i < iterations; i++) {
            final String sessionId = "concurrent-session-" + i;
            Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
            registry.registerSession(sessionId, sink);

            executor.submit(
                    () -> {
                        try {
                            registry.subscribe(sessionId, List.of("btcusdt@trade"));
                        } finally {
                            registry.unregisterSession(sessionId);
                            latch.countDown();
                        }
                    });
        }

        boolean completed = latch.await(5, TimeUnit.SECONDS);
        executor.shutdown();
        assertThat(completed).isTrue();
        assertThat(registry.getActiveSessionCount()).isZero();
    }

    @Test
    @DisplayName(
            "Should reject switching to different user while preserving public streams and"
                    + " purging private streams")
    void shouldPurgePrivateSubscriptionsOnReauthenticationWithDifferentUser() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        assertThat(registry.authenticateSession("session-1", "user-1", FUTURE_EXPIRY))
                .isEqualTo(AuthSessionResult.AUTHENTICATED);
        SubscriptionResult result =
                registry.subscribe(
                        "session-1", List.of("btcusdt@trade", "account@order", "account@balance"));
        assertThat(result).isEqualTo(SubscriptionResult.SUCCESS);
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactlyInAnyOrder("btcusdt@trade", "account@order", "account@balance");

        // Re-authenticate as a different user -> rejected & de-authenticated
        assertThat(registry.authenticateSession("session-1", "user-2", FUTURE_EXPIRY))
                .isEqualTo(AuthSessionResult.USER_MISMATCH);
        assertThat(registry.getSessionUserId("session-1")).isEmpty();

        // Public streams should remain, private streams must be purged
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactly("btcusdt@trade")
                .doesNotContain("account@order", "account@balance");
    }

    @Test
    @DisplayName(
            "Should de-authenticate session and purge private streams while keeping public streams")
    void shouldDeauthenticateSessionAndPurgePrivateStreams() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        registry.registerSession("session-1", sink);
        registry.authenticateSession("session-1", "user-1", FUTURE_EXPIRY);
        registry.subscribe(
                "session-1", List.of("btcusdt@trade", "account@order", "account@balance"));

        assertThat(registry.isSessionAuthenticated("session-1")).isTrue();
        assertThat(registry.getSessionUserId("session-1")).contains("user-1");
        assertThat(registry.getSubscriptions("session-1"))
                .containsExactlyInAnyOrder("btcusdt@trade", "account@order", "account@balance");

        // De-authenticate session
        registry.deauthenticateSession("session-1");

        assertThat(registry.isSessionAuthenticated("session-1")).isFalse();
        assertThat(registry.getSessionUserId("session-1")).isEmpty();
        // Public streams preserved, private streams purged
        assertThat(registry.getSubscriptions("session-1")).containsExactly("btcusdt@trade");

        // Broadcast to user-1 should not be received
        registry.broadcastUser("user-1", "account@order", Map.of("orderId", "secret-1"));
        assertThat(received).isEmpty();

        // Broadcast to public stream should still be received
        registry.broadcast("btcusdt@trade", Map.of("price", "65000"));
        assertThat(received).hasSize(1);
    }

    @Test
    @DisplayName(
            "Should return INVALID_STREAM when unsubscribing with invalid stream pattern or empty list")
    void shouldReturnInvalidStreamWhenUnsubscribingWithInvalidPattern() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        registry.registerSession("session-1", sink);

        UnsubscribeResult result1 = registry.unsubscribe("session-1", List.of("invalid_stream"));
        assertThat(result1).isEqualTo(UnsubscribeResult.INVALID_STREAM);

        UnsubscribeResult result2 = registry.unsubscribe("session-1", List.of());
        assertThat(result2).isEqualTo(UnsubscribeResult.INVALID_STREAM);

        UnsubscribeResult result3 = registry.unsubscribe("session-1", null);
        assertThat(result3).isEqualTo(UnsubscribeResult.INVALID_STREAM);
    }

    @Test
    @DisplayName("Should send direct message to session using sendToSession")
    void shouldSendDirectMessageToSession() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        registry.registerSession("session-1", sink);

        boolean sent = registry.sendToSession("session-1", "{\"id\":1,\"result\":\"pong\"}");
        assertThat(sent).isTrue();
        assertThat(received).containsExactly("{\"id\":1,\"result\":\"pong\"}");

        boolean sentUnknown = registry.sendToSession("unknown-session", "{\"test\":true}");
        assertThat(sentUnknown).isFalse();
    }

    @Test
    @DisplayName(
            "Should detect slow consumer and unregister session when buffer overflows in sendToSession")
    void shouldDetectSlowConsumerInSendToSession() {
        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(1, false);
        sink.asFlux()
                .subscribe(
                        new BaseSubscriber<>() {
                            @Override
                            protected void hookOnSubscribe(Subscription subscription) {
                                // Request 0 items to simulate an unresponsive consumer
                            }
                        });
        registry.registerSession("session-slow", sink);

        // Fill buffer (capacity 1)
        assertThat(registry.sendToSession("session-slow", "msg-1")).isTrue();

        // 2nd message overflows buffer
        boolean overflowSent = registry.sendToSession("session-slow", "msg-2");
        assertThat(overflowSent).isFalse();
        assertThat(registry.isSessionRegistered("session-slow")).isFalse();
    }

    @Test
    @DisplayName("hasSubscribers should return true only when active subscribers exist")
    void hasSubscribers_shouldTrackActiveSubscriptions() {
        assertThat(registry.hasSubscribers(null)).isFalse();
        assertThat(registry.hasSubscribers("  ")).isFalse();
        assertThat(registry.hasSubscribers("account@order")).isFalse();
        assertThat(registry.hasSubscribers("btcusdt@trade")).isFalse();

        registry.registerSession("session-sub");
        assertThat(registry.hasSubscribers("btcusdt@trade")).isFalse();

        registry.subscribe("session-sub", List.of("btcusdt@trade"));
        assertThat(registry.hasSubscribers("btcusdt@trade")).isTrue();
        assertThat(registry.hasSubscribers("BTCUSDT@TRADE")).isTrue();

        registry.unsubscribe("session-sub", List.of("btcusdt@trade"));
        assertThat(registry.hasSubscribers("btcusdt@trade")).isFalse();

        registry.subscribe("session-sub", List.of("ethusdt@ticker"));
        assertThat(registry.hasSubscribers("ethusdt@ticker")).isTrue();

        registry.unregisterSession("session-sub");
        assertThat(registry.hasSubscribers("ethusdt@ticker")).isFalse();
    }

    @Test
    @DisplayName(
            "Should lazily expire session on broadcastUser, push SESSION_EXPIRED once, and"
                    + " preserve public streams")
    void shouldLazilyExpireSessionOnBroadcastUserAndPushNotificationOnce() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        DefaultWebSocketSubscriptionRegistry timedRegistry =
                new DefaultWebSocketSubscriptionRegistry(
                        objectMapper, GatewayWebSocketProperties.DEFAULT, clock);

        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> received = new ArrayList<>();
        sink.asFlux().subscribe(received::add);

        timedRegistry.registerSession("session-ttl", sink);
        Instant expiry = clock.instant().plusSeconds(900);
        assertThat(timedRegistry.authenticateSession("session-ttl", "user-1", expiry))
                .isEqualTo(AuthSessionResult.AUTHENTICATED);
        timedRegistry.subscribe("session-ttl", List.of("btcusdt@trade", "account@order"));

        // Advance clock past expiry
        clock.advanceSeconds(901);

        // Broadcast private data -> must NOT deliver order update, must push SESSION_EXPIRED once
        timedRegistry.broadcastUser("user-1", "account@order", Map.of("orderId", "secret-99"));
        assertThat(received).hasSize(1);
        assertThat(received.getFirst())
                .contains("\"stream\":\"account@auth\"")
                .contains("\"event\":\"SESSION_EXPIRED\"")
                .doesNotContain("secret-99");

        // Subsequent checks / sweeps must NOT push duplicate SESSION_EXPIRED events
        assertThat(timedRegistry.isSessionAuthenticated("session-ttl")).isFalse();
        assertThat(timedRegistry.expireStaleSessions()).isZero();
        assertThat(received).hasSize(1);

        // Private stream purged, public stream still active
        assertThat(timedRegistry.getSubscriptions("session-ttl")).containsExactly("btcusdt@trade");
        assertThat(timedRegistry.subscribe("session-ttl", List.of("account@order")))
                .isEqualTo(SubscriptionResult.UNAUTHORIZED);

        timedRegistry.broadcast("btcusdt@trade", Map.of("price", "70000"));
        assertThat(received).hasSize(2);
    }

    @Test
    @DisplayName("Should sweep expired sessions proactively via expireStaleSessions")
    void shouldSweepExpiredSessionsProactively() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        DefaultWebSocketSubscriptionRegistry timedRegistry =
                new DefaultWebSocketSubscriptionRegistry(
                        objectMapper, GatewayWebSocketProperties.DEFAULT, clock);

        Sinks.Many<String> shortSink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        Sinks.Many<String> longSink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        List<String> shortReceived = new ArrayList<>();
        List<String> longReceived = new ArrayList<>();
        shortSink.asFlux().subscribe(shortReceived::add);
        longSink.asFlux().subscribe(longReceived::add);

        timedRegistry.registerSession("short-session", shortSink);
        timedRegistry.registerSession("long-session", longSink);

        timedRegistry.authenticateSession(
                "short-session", "user-short", clock.instant().plusSeconds(60));
        timedRegistry.authenticateSession(
                "long-session", "user-long", clock.instant().plusSeconds(900));
        timedRegistry.subscribe("short-session", List.of("account@order"));
        timedRegistry.subscribe("long-session", List.of("account@order"));

        clock.advanceSeconds(61);

        assertThat(timedRegistry.expireStaleSessions()).isEqualTo(1);
        assertThat(timedRegistry.isSessionAuthenticated("short-session")).isFalse();
        assertThat(timedRegistry.isSessionAuthenticated("long-session")).isTrue();
        assertThat(shortReceived).hasSize(1);
        assertThat(shortReceived.getFirst()).contains("SESSION_EXPIRED");
        assertThat(longReceived).isEmpty();
    }

    @Test
    @DisplayName(
            "Should renew expiry on same-user re-auth and return EXPIRED/SESSION_NOT_FOUND for"
                    + " invalid inputs")
    void shouldRenewSameUserExpiryAndHandleInvalidAuthInputs() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        DefaultWebSocketSubscriptionRegistry timedRegistry =
                new DefaultWebSocketSubscriptionRegistry(
                        objectMapper, GatewayWebSocketProperties.DEFAULT, clock);

        assertThat(
                        timedRegistry.authenticateSession(
                                "missing-session", "user-1", clock.instant().plusSeconds(60)))
                .isEqualTo(AuthSessionResult.SESSION_NOT_FOUND);

        Sinks.Many<String> sink = Sinks.many().multicast().onBackpressureBuffer(512, false);
        timedRegistry.registerSession("session-renew", sink);

        assertThat(
                        timedRegistry.authenticateSession(
                                "session-renew", "user-1", clock.instant().minusSeconds(1)))
                .isEqualTo(AuthSessionResult.EXPIRED);

        assertThat(
                        timedRegistry.authenticateSession(
                                "session-renew", "user-1", clock.instant().plusSeconds(60)))
                .isEqualTo(AuthSessionResult.AUTHENTICATED);
        timedRegistry.subscribe("session-renew", List.of("account@order"));

        // Renew same user before expiry
        clock.advanceSeconds(30);
        assertThat(
                        timedRegistry.authenticateSession(
                                "session-renew", "user-1", clock.instant().plusSeconds(900)))
                .isEqualTo(AuthSessionResult.AUTHENTICATED);

        // Advance past original expiry -> still authenticated and private stream preserved
        clock.advanceSeconds(60);
        assertThat(timedRegistry.isSessionAuthenticated("session-renew")).isTrue();
        assertThat(timedRegistry.getSubscriptions("session-renew"))
                .containsExactly("account@order");
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
