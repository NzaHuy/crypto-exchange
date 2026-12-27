package com.cryptoexchange.gateway.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.CandleUpdateEvent;
import com.cryptoexchange.common.event.DepthUpdateEvent;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TickerUpdateEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.gateway.ApiGatewayApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.reactive.context.ReactiveWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(GatewayBroadcastIT.KafkaTopicTestConfiguration.class)
@Testcontainers
class GatewayBroadcastIT {

    private static KeyPair testKeyPair;

    @Container static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    @LocalServerPort private int port;

    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    private ObjectMapper objectMapper;
    private ReactorNettyWebSocketClient client;
    private URI wsUri;

    @TestConfiguration(proxyBeanMethods = false)
    static class KafkaTopicTestConfiguration {

        @Bean
        NewTopic tradesTopic() {
            return TopicBuilder.name(KafkaTopicConstants.TRADES).partitions(1).replicas(1).build();
        }

        @Bean
        NewTopic marketDataTicksTopic() {
            return TopicBuilder.name(KafkaTopicConstants.MARKET_DATA_TICKS)
                    .partitions(1)
                    .replicas(1)
                    .build();
        }

        @Bean
        NewTopic orderEventsTopic() {
            return TopicBuilder.name(KafkaTopicConstants.ORDER_EVENTS)
                    .partitions(1)
                    .replicas(1)
                    .build();
        }

        @Bean
        NewTopic balanceEventsTopic() {
            return TopicBuilder.name(KafkaTopicConstants.BALANCE_EVENTS)
                    .partitions(1)
                    .replicas(1)
                    .build();
        }
    }

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        testKeyPair = kpg.generateKeyPair();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.listener.auto-startup", () -> "true");
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
    }

    @BeforeEach
    void setUp() throws InterruptedException {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        client = new ReactorNettyWebSocketClient();
        wsUri = URI.create("ws://localhost:" + port + "/ws");
        awaitKafkaConsumersReady(listenerEndpointRegistry);
    }

    @Test
    @DisplayName(
            "Should subscribe to btcusdt@trade and btc_usdt@trade, receive trade produced on"
                    + " Kafka, and verify Binance format")
    void subscribeTrade_produceKafkaTrade_shouldDeliverBinanceTradeMessage() throws Exception {
        try (TestWebSocketClientSession wsBinance = new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession wsCanonical =
                        new TestWebSocketClientSession(client, wsUri)) {
            // 1. Subscribe clients to btcusdt@trade and btc_usdt@trade
            wsBinance.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":1}");
            JsonNode ackBinance = objectMapper.readTree(wsBinance.receive(5));
            assertThat(ackBinance.get("id").asLong()).isEqualTo(1L);
            assertThat(ackBinance.get("result").isNull()).isTrue();

            wsCanonical.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"btc_usdt@trade\"],\"id\":1}");
            JsonNode ackCanonical = objectMapper.readTree(wsCanonical.receive(5));
            assertThat(ackCanonical.get("id").asLong()).isEqualTo(1L);
            assertThat(ackCanonical.get("result").isNull()).isTrue();

            // 2. Produce TradeExecutedEvent to trading.trades
            Instant tradeTime = Instant.ofEpochMilli(1700000001000L);
            TradeExecutedEvent tradeEvent =
                    createTradeEvent(
                            "BTC_USDT",
                            tradeTime,
                            8899L,
                            new BigDecimal("65000.50"),
                            new BigDecimal("0.25000"));

            kafkaTemplate
                    .send(
                            KafkaTopicConstants.TRADES,
                            "BTC_USDT",
                            objectMapper.writeValueAsString(tradeEvent))
                    .get();

            // 3. Receive and verify Binance trade message on both subscriptions
            assertTradePayload(wsBinance.receive(10), "btcusdt@trade");
            assertTradePayload(wsCanonical.receive(10), "btc_usdt@trade");
        }
    }

    @Test
    @DisplayName("Should deliver only ticker updates to a ticker subscriber")
    void subscribeTicker_produceKafkaTickerAndCandle_shouldDeliverOnlyTicker() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            ws.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@ticker\"],\"id\":2}");
            assertThat(ws.receive(5)).isNotNull();

            publishMarketTick("BTC_USDT", createCandleEvent(false));

            // Produce TickerUpdateEvent to marketdata.ticks -> must be delivered
            Instant tickerTime = Instant.ofEpochMilli(1700000002000L);
            TickerUpdateEvent tickerEvent = createTickerEvent("BTC_USDT", tickerTime);
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.MARKET_DATA_TICKS,
                            "BTC_USDT",
                            objectMapper.writeValueAsString(tickerEvent))
                    .get();

            String wsMessage = ws.receive(10);
            assertThat(wsMessage).isNotNull();

            JsonNode root = objectMapper.readTree(wsMessage);
            assertThat(root.get("stream").asText()).isEqualTo("btcusdt@ticker");

            JsonNode data = root.get("data");
            assertThat(data.get("e").asText()).isEqualTo("24hrTicker");
            assertThat(data.get("E").asLong()).isEqualTo(1700000002000L);
            assertThat(data.get("s").asText()).isEqualTo("BTCUSDT");
            assertThat(data.get("c").asText()).isEqualTo("65000.00");
            assertThat(data.get("o").asText()).isEqualTo("63500.00");
            assertThat(data.get("p").asText()).isEqualTo("1500.00");
            assertThat(data.get("P").asText()).isEqualTo("2.36");
            assertThat(data.get("h").asText()).isEqualTo("66000.00");
            assertThat(data.get("l").asText()).isEqualTo("63500.00");
            assertThat(data.get("v").asText()).isEqualTo("10000.5");
            assertThat(data.get("q").asText()).isEqualTo("650032500.00");
        }
    }

    @Test
    @DisplayName("Should isolate trade and ticker deliveries to matching stream subscriptions only")
    void unsubscribedStreams_produceTradeAndTicker_shouldIsolateToMatchingSubscribers()
            throws Exception {
        try (TestWebSocketClientSession wsTradeOnly =
                        new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession wsTickerOnly =
                        new TestWebSocketClientSession(client, wsUri)) {
            wsTradeOnly.send("{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@trade\"],\"id\":3}");
            assertThat(wsTradeOnly.receive(5)).isNotNull();

            wsTickerOnly.send(
                    "{\"method\":\"SUBSCRIBE\",\"params\":[\"btcusdt@ticker\"],\"id\":4}");
            assertThat(wsTickerOnly.receive(5)).isNotNull();

            // Produce ETH_USDT trade and ticker -> neither client should receive them
            TradeExecutedEvent ethTrade =
                    createTradeEvent(
                            "ETH_USDT",
                            Instant.now(),
                            5001L,
                            new BigDecimal("3500.00"),
                            new BigDecimal("1.0"));
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.TRADES,
                            "ETH_USDT",
                            objectMapper.writeValueAsString(ethTrade))
                    .get();

            TickerUpdateEvent ethTicker = createTickerEvent("ETH_USDT", Instant.now());
            kafkaTemplate
                    .send(
                            KafkaTopicConstants.MARKET_DATA_TICKS,
                            "ETH_USDT",
                            objectMapper.writeValueAsString(ethTicker))
                    .get();

            assertThat(wsTradeOnly.receive(1)).isNull();
            assertThat(wsTickerOnly.receive(1)).isNull();
        }
    }

    @Test
    void subscribeKline_shouldReceiveFormingAndClosedCandlesForItsInterval() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession other = new TestWebSocketClientSession(client, wsUri)) {
            ws.send(
                    """
                    {"method":"SUBSCRIBE","params":["btcusdt@kline_1m"],"id":5}
                    """);
            other.send(
                    """
                    {"method":"SUBSCRIBE","params":["btcusdt@kline_5m","ethusdt@kline_1m"],"id":6}
                    """);
            assertThat(objectMapper.readTree(ws.receive(5)).get("result").isNull()).isTrue();
            assertThat(objectMapper.readTree(other.receive(5)).get("result").isNull()).isTrue();

            publishMarketTick("BTC_USDT", createCandleEvent(false));
            publishMarketTick("BTC_USDT", createCandleEvent(true));

            assertKlineUpdate(ws.receive(10), false);
            assertKlineUpdate(ws.receive(10), true);
            assertThat(other.receive(1)).isNull();
        }
    }

    @Test
    void subscribeDepth20_shouldReceivePartialBookSnapshotsForItsSymbol() throws Exception {
        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession other = new TestWebSocketClientSession(client, wsUri)) {
            ws.send(
                    """
                    {"method":"SUBSCRIBE","params":["btc_usdt@depth20"],"id":7}
                    """);
            other.send(
                    """
                    {"method":"SUBSCRIBE","params":["ethusdt@depth20","btcusdt@depth5"],"id":8}
                    """);
            assertThat(objectMapper.readTree(ws.receive(5)).get("result").isNull()).isTrue();
            assertThat(objectMapper.readTree(other.receive(5)).get("result").isNull()).isTrue();

            publishMarketTick("BTC_USDT", createDepthEvent(1984));
            publishMarketTick("BTC_USDT", createDepthEvent(1984));
            publishMarketTick("BTC_USDT", createDepthEvent(1983));
            publishMarketTick("BTC_USDT", createDepthEvent(1985));

            assertDepthUpdate(ws.receive(10), 1984);
            assertDepthUpdate(ws.receive(10), 1985);
            assertThat(other.receive(1)).isNull();
        }
    }

    @Test
    void subscribeKline_shouldBroadcastToClientsOnBothGatewayReplicas() throws Exception {
        try (var replica =
                (ReactiveWebServerApplicationContext)
                        new SpringApplicationBuilder(ApiGatewayApplication.class)
                                .run(
                                        "--server.port=0",
                                        "--spring.kafka.bootstrap-servers="
                                                + KAFKA.getBootstrapServers(),
                                        "--spring.kafka.listener.auto-startup=true",
                                        "--jwt.public-key="
                                                + TestJwtUtils.toPem(testKeyPair.getPublic()),
                                        "--jwt.issuer=crypto-exchange")) {
            KafkaListenerEndpointRegistry replicaListeners =
                    replica.getBean(KafkaListenerEndpointRegistry.class);
            awaitKafkaConsumersReady(replicaListeners);
            URI replicaUri =
                    URI.create("ws://localhost:" + replica.getWebServer().getPort() + "/ws");
            try (TestWebSocketClientSession first = new TestWebSocketClientSession(client, wsUri);
                    TestWebSocketClientSession second =
                            new TestWebSocketClientSession(client, replicaUri)) {
                String subscribe =
                        """
                        {"method":"SUBSCRIBE","params":["btcusdt@kline_1m"],"id":9}
                        """;
                first.send(subscribe);
                second.send(subscribe);
                assertThat(objectMapper.readTree(first.receive(5)).get("result").isNull()).isTrue();
                assertThat(objectMapper.readTree(second.receive(5)).get("result").isNull())
                        .isTrue();

                publishMarketTick("BTC_USDT", createCandleEvent(true));

                assertKlineUpdate(first.receive(10), true);
                assertKlineUpdate(second.receive(10), true);
            }
        }
    }

    @Test
    @DisplayName(
            "Should isolate account@order and account@balance updates to the authenticated owner"
                    + " and cover full order lifecycle")
    void privateStreams_shouldDeliverOnlyAuthenticatedUsersOwnOrderAndBalanceUpdates()
            throws Exception {
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        Instant expiry = Instant.now().plusSeconds(300);
        String tokenA =
                TestJwtUtils.createToken(
                        testKeyPair.getPrivate(),
                        userA.toString(),
                        "ROLE_USER",
                        "crypto-exchange",
                        expiry);
        String tokenB =
                TestJwtUtils.createToken(
                        testKeyPair.getPrivate(),
                        userB.toString(),
                        "ROLE_USER",
                        "crypto-exchange",
                        expiry);

        try (TestWebSocketClientSession wsA = new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession wsB = new TestWebSocketClientSession(client, wsUri);
                TestWebSocketClientSession wsAnon = new TestWebSocketClientSession(client, wsUri)) {
            authenticate(wsA, tokenA, 1);
            authenticate(wsB, tokenB, 2);

            subscribePrivate(wsA, 3);
            subscribePrivate(wsB, 4);

            // Unauthenticated client cannot subscribe to private streams
            wsAnon.send(
                    """
                    {"method":"SUBSCRIBE","params":["account@order","account@balance"],"id":5}
                    """);
            JsonNode anonErr = objectMapper.readTree(wsAnon.receive(5));
            assertThat(anonErr.get("error").get("code").asInt()).isEqualTo(-32001);

            UUID orderA = UUID.randomUUID();
            UUID orderB = UUID.randomUUID();
            Instant now = Instant.ofEpochMilli(1700000500000L);

            publishEvent(
                    KafkaTopicConstants.ORDER_EVENTS,
                    "BTC_USDT",
                    new OrderAcceptedEvent(
                            UUID.randomUUID(),
                            now,
                            "trace-a",
                            orderA,
                            userA,
                            "cid-a",
                            Symbol.of("BTC_USDT"),
                            OrderSide.BUY,
                            OrderType.LIMIT,
                            new BigDecimal("65000.00"),
                            new BigDecimal("0.20"),
                            TimeInForce.GTC,
                            null,
                            OrderStatus.NEW));

            publishEvent(
                    KafkaTopicConstants.ORDER_EVENTS,
                    "BTC_USDT",
                    new OrderTriggeredEvent(
                            UUID.randomUUID(),
                            now,
                            "trace-a-trg",
                            orderA,
                            userA,
                            "cid-a",
                            Symbol.of("BTC_USDT"),
                            OrderSide.BUY,
                            new BigDecimal("65000.00"),
                            new BigDecimal("0.20"),
                            TimeInForce.GTC,
                            new BigDecimal("64800.00"),
                            OrderStatus.TRIGGERED));

            publishEvent(
                    KafkaTopicConstants.TRADES,
                    "BTC_USDT",
                    new TradeExecutedEvent(
                            UUID.randomUUID(),
                            now,
                            "trace-trade",
                            UUID.randomUUID(),
                            "BTC_USDT",
                            new BigDecimal("65000.00"),
                            new BigDecimal("0.20"),
                            101L,
                            new TradeParticipant(
                                    orderA,
                                    userA,
                                    OrderSide.BUY,
                                    new BigDecimal("0.00020000"),
                                    "BTC",
                                    OrderStatus.FILLED,
                                    new BigDecimal("0.20"),
                                    new BigDecimal("65000.00"),
                                    BigDecimal.ZERO),
                            new TradeParticipant(
                                    orderB,
                                    userB,
                                    OrderSide.SELL,
                                    new BigDecimal("13.00000000"),
                                    "USDT",
                                    OrderStatus.FILLED,
                                    new BigDecimal("0.20"),
                                    new BigDecimal("65000.00"),
                                    BigDecimal.ZERO)));

            publishEvent(
                    KafkaTopicConstants.ORDER_EVENTS,
                    "BTC_USDT",
                    new OrderCancelledEvent(
                            UUID.randomUUID(),
                            now,
                            null,
                            orderA,
                            userA,
                            Symbol.of("BTC_USDT"),
                            OrderSide.BUY,
                            new BigDecimal("65000.00"),
                            new BigDecimal("0.10"),
                            new BigDecimal("6500.00"),
                            CancellationReason.USER_REQUESTED,
                            new BigDecimal("0.10")));

            publishEvent(
                    KafkaTopicConstants.ORDER_EVENTS,
                    "BTC_USDT",
                    new OrderExpiredEvent(
                            UUID.randomUUID(),
                            now,
                            null,
                            orderA,
                            userA,
                            Symbol.of("BTC_USDT"),
                            OrderSide.BUY,
                            null,
                            new BigDecimal("0.05"),
                            null,
                            new BigDecimal("0.15")));

            publishEvent(
                    KafkaTopicConstants.ORDER_EVENTS,
                    "BTC_USDT",
                    new OrderRejectedEvent(
                            UUID.randomUUID(),
                            now,
                            null,
                            orderA,
                            userA,
                            "BTC_USDT",
                            OrderSide.BUY,
                            new BigDecimal("65000.00"),
                            new BigDecimal("0.20"),
                            new BigDecimal("13000.00"),
                            ErrorCode.INVALID_INPUT,
                            "FOK rejected"));

            publishEvent(
                    KafkaTopicConstants.BALANCE_EVENTS,
                    userA.toString(),
                    new BalanceUpdatedEvent(
                            UUID.randomUUID(),
                            now,
                            "trace-bal-a",
                            userA,
                            BalanceUpdateReason.TRADE_SETTLEMENT,
                            "trade-101",
                            List.of(
                                    BalanceUpdatedEvent.BalanceSnapshot.of(
                                            "USDT",
                                            new BigDecimal("9500.00000000"),
                                            BigDecimal.ZERO),
                                    BalanceUpdatedEvent.BalanceSnapshot.of(
                                            "BTC",
                                            new BigDecimal("0.19980000"),
                                            BigDecimal.ZERO))));

            // User A receives all 6 order lifecycle updates + 1 balance update
            List<String> receivedOrderTypesA = new ArrayList<>();
            JsonNode balanceMsgA = null;
            for (int i = 0; i < 7; i++) {
                JsonNode msg = objectMapper.readTree(wsA.receive(10));
                String stream = msg.get("stream").asText();
                JsonNode data = msg.get("data");
                assertThat(data.has("userId")).isFalse();
                assertThat(data.toString()).doesNotContain(userB.toString());
                assertThat(data.toString()).doesNotContain(orderB.toString());
                if ("account@order".equals(stream)) {
                    receivedOrderTypesA.add(data.get("eventType").asText());
                    assertThat(data.get("orderId").asText()).isEqualTo(orderA.toString());
                } else {
                    assertThat(stream).isEqualTo("account@balance");
                    balanceMsgA = data;
                }
            }
            assertThat(receivedOrderTypesA)
                    .containsExactlyInAnyOrder(
                            "ORDER_ACCEPTED",
                            "ORDER_TRIGGERED",
                            "ORDER_TRADE",
                            "ORDER_CANCELLED",
                            "ORDER_EXPIRED",
                            "ORDER_REJECTED");
            assertThat(balanceMsgA).isNotNull();
            assertThat(balanceMsgA.get("reason").asText()).isEqualTo("TRADE_SETTLEMENT");
            assertThat(balanceMsgA.get("balances")).hasSize(2);

            // User B receives ONLY its own ORDER_TRADE message (isMaker=false) and nothing else
            JsonNode msgB = objectMapper.readTree(wsB.receive(10));
            assertThat(msgB.get("stream").asText()).isEqualTo("account@order");
            JsonNode dataB = msgB.get("data");
            assertThat(dataB.get("eventType").asText()).isEqualTo("ORDER_TRADE");
            assertThat(dataB.get("orderId").asText()).isEqualTo(orderB.toString());
            assertThat(dataB.get("isMaker").asBoolean()).isFalse();
            assertThat(dataB.toString()).doesNotContain(userA.toString());
            assertThat(dataB.toString()).doesNotContain(orderA.toString());
            assertThat(wsB.receive(1)).isNull();
            assertThat(wsAnon.receive(1)).isNull();
        }
    }

    @Test
    @DisplayName("Should stop delivering private updates and emit SESSION_EXPIRED once JWT expires")
    void expiredSession_shouldNotReceivePrivateUpdatesAndEmitSessionExpired() throws Exception {
        UUID user = UUID.randomUUID();
        Instant shortExpiry = Instant.now().plusSeconds(2);
        String token =
                TestJwtUtils.createToken(
                        testKeyPair.getPrivate(),
                        user.toString(),
                        "ROLE_USER",
                        "crypto-exchange",
                        shortExpiry);

        try (TestWebSocketClientSession ws = new TestWebSocketClientSession(client, wsUri)) {
            authenticate(ws, token, 1);
            subscribePrivate(ws, 2);

            Thread.sleep(2300);

            publishEvent(
                    KafkaTopicConstants.BALANCE_EVENTS,
                    user.toString(),
                    new BalanceUpdatedEvent(
                            UUID.randomUUID(),
                            Instant.now(),
                            "trace-exp",
                            user,
                            BalanceUpdateReason.DEPOSIT,
                            "tx-exp",
                            List.of(
                                    BalanceUpdatedEvent.BalanceSnapshot.of(
                                            "USDT",
                                            new BigDecimal("500.00000000"),
                                            BigDecimal.ZERO))));

            JsonNode expiredMsg = objectMapper.readTree(ws.receive(10));
            assertThat(expiredMsg.get("stream").asText()).isEqualTo("account@auth");
            assertThat(expiredMsg.get("data").get("event").asText()).isEqualTo("SESSION_EXPIRED");
            assertThat(ws.receive(1)).isNull();
        }
    }

    private void authenticate(TestWebSocketClientSession ws, String jwt, int id) throws Exception {
        ws.send(String.format("{\"method\":\"AUTH\",\"params\":[\"%s\"],\"id\":%d}", jwt, id));
        JsonNode ack = objectMapper.readTree(ws.receive(5));
        assertThat(ack.get("result").get("authenticated").asBoolean()).isTrue();
    }

    private void subscribePrivate(TestWebSocketClientSession ws, int id) throws Exception {
        ws.send(
                String.format(
                        "{\"method\":\"SUBSCRIBE\",\"params\":[\"account@order\",\"account@balance\"],\"id\":%d}",
                        id));
        JsonNode ack = objectMapper.readTree(ws.receive(5));
        assertThat(ack.get("result").isNull()).isTrue();
    }

    private void publishEvent(String topic, String key, DomainEvent event) throws Exception {
        kafkaTemplate
                .send(topic, key, objectMapper.writeValueAsString(event))
                .get(10, TimeUnit.SECONDS);
    }

    private void assertDepthUpdate(String message, long expectedUpdateId) throws Exception {
        assertThat(message).isNotNull();
        JsonNode root = objectMapper.readTree(message);
        assertThat(root.get("stream").asText()).isEqualTo("btc_usdt@depth20");
        JsonNode data = root.get("data");
        assertThat(data.get("lastUpdateId").asLong()).isEqualTo(expectedUpdateId);
        assertThat(data.get("bids")).isEqualTo(objectMapper.readTree("[[\"65000.00\",\"0.25\"]]"));
        assertThat(data.get("asks"))
                .isEqualTo(objectMapper.readTree("[[\"65001.00\",\"0.00000001\"]]"));
    }

    private static DepthUpdateEvent createDepthEvent(long updateId) {
        return new DepthUpdateEvent(
                UUID.randomUUID(),
                Instant.parse("2026-09-22T10:15:30Z"),
                null,
                Symbol.of("BTC_USDT"),
                updateId,
                List.of(
                        new DepthUpdateEvent.Level(
                                new BigDecimal("65000.00"), new BigDecimal("0.25"))),
                List.of(
                        new DepthUpdateEvent.Level(
                                new BigDecimal("65001.00"), new BigDecimal("0.00000001"))));
    }

    private void assertKlineUpdate(String message, boolean closed) throws Exception {
        assertThat(message).isNotNull();
        JsonNode root = objectMapper.readTree(message);
        assertThat(root.get("stream").asText()).isEqualTo("btcusdt@kline_1m");
        JsonNode data = root.get("data");
        assertThat(data.get("e").asText()).isEqualTo("kline");
        assertThat(data.get("E").asLong()).isEqualTo(1700000040000L);
        assertThat(data.get("s").asText()).isEqualTo("BTCUSDT");
        JsonNode kline = data.get("k");
        assertThat(kline.get("t").asLong()).isEqualTo(1699999980000L);
        assertThat(kline.get("T").asLong()).isEqualTo(1700000039999L);
        assertThat(kline.get("s").asText()).isEqualTo("BTCUSDT");
        assertThat(kline.get("i").asText()).isEqualTo("1m");
        assertThat(kline.get("o").textValue()).isEqualTo("64500.00");
        assertThat(kline.get("h").textValue()).isEqualTo("65500.00");
        assertThat(kline.get("l").textValue()).isEqualTo("64000.00");
        assertThat(kline.get("c").textValue()).isEqualTo("65000.00");
        assertThat(kline.get("v").textValue()).isEqualTo("15.2");
        assertThat(kline.get("x").booleanValue()).isEqualTo(closed);
    }

    private void publishMarketTick(String symbol, DomainEvent event) throws Exception {
        kafkaTemplate
                .send(
                        KafkaTopicConstants.MARKET_DATA_TICKS,
                        symbol,
                        objectMapper.writeValueAsString(event))
                .get(10, TimeUnit.SECONDS);
    }

    private static CandleUpdateEvent createCandleEvent(boolean closed) {
        return new CandleUpdateEvent(
                UUID.randomUUID(),
                Instant.ofEpochMilli(1700000040000L),
                null,
                "BTC_USDT",
                CandleInterval.ONE_MINUTE,
                Instant.ofEpochMilli(1699999980000L),
                Instant.ofEpochMilli(1700000039999L),
                new BigDecimal("64500.00"),
                new BigDecimal("65500.00"),
                new BigDecimal("64000.00"),
                new BigDecimal("65000.00"),
                new BigDecimal("15.2"),
                closed);
    }

    private static void awaitKafkaConsumersReady(KafkaListenerEndpointRegistry registry)
            throws InterruptedException {
        Collection<MessageListenerContainer> containers = registry.getListenerContainers();
        assertThat(containers).hasSize(4);
        assertThat(containers)
                .extracting(MessageListenerContainer::getGroupId)
                .containsOnly(containers.iterator().next().getGroupId());
        assertThat(containers.iterator().next().getGroupId()).startsWith("gateway-broadcast-");

        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadlineNanos) {
            boolean allReady =
                    containers.stream()
                            .allMatch(
                                    c ->
                                            c.isRunning()
                                                    && c.getAssignedPartitions() != null
                                                    && !c.getAssignedPartitions().isEmpty()
                                                    && hasCompletedInitialFetch(c));
            if (allReady) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Kafka listener containers did not complete initial assignment");
    }

    private static boolean hasCompletedInitialFetch(MessageListenerContainer container) {
        return container.metrics().values().stream()
                .flatMap(m -> m.entrySet().stream())
                .anyMatch(
                        entry ->
                                "fetch-total".equals(entry.getKey().name())
                                        && entry.getValue().metricValue() instanceof Number count
                                        && count.doubleValue() >= 1.0);
    }

    private void assertTradePayload(String wsMessage, String expectedStream) throws Exception {
        assertThat(wsMessage).isNotNull();
        JsonNode root = objectMapper.readTree(wsMessage);
        assertThat(root.get("stream").asText()).isEqualTo(expectedStream);

        JsonNode data = root.get("data");
        assertThat(data.get("e").asText()).isEqualTo("trade");
        assertThat(data.get("E").asLong()).isEqualTo(1700000001000L);
        assertThat(data.get("s").asText()).isEqualTo("BTCUSDT");
        assertThat(data.get("t").asLong()).isEqualTo(8899L);
        assertThat(data.get("p").asText()).isEqualTo("65000.50");
        assertThat(data.get("q").asText()).isEqualTo("0.25000");
        assertThat(data.get("T").asLong()).isEqualTo(1700000001000L);
        assertThat(data.get("m").asBoolean()).isTrue();
        assertThat(data.get("M").asBoolean()).isTrue();
        // Verify sensitive user IDs and order IDs are not present
        assertThat(data.has("b")).isFalse();
        assertThat(data.has("a")).isFalse();
    }

    private static TradeExecutedEvent createTradeEvent(
            String symbol,
            Instant tradeTime,
            long tradeSequence,
            BigDecimal price,
            BigDecimal quantity) {
        TradeParticipant maker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.BUY,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        quantity,
                        price,
                        BigDecimal.ZERO);
        TradeParticipant taker =
                new TradeParticipant(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        "USDT",
                        OrderStatus.FILLED,
                        quantity,
                        price,
                        BigDecimal.ZERO);
        return new TradeExecutedEvent(
                UUID.randomUUID(),
                tradeTime,
                "trace-it-trade",
                UUID.randomUUID(),
                symbol,
                price,
                quantity,
                tradeSequence,
                maker,
                taker);
    }

    private static TickerUpdateEvent createTickerEvent(String symbol, Instant timestamp) {
        return new TickerUpdateEvent(
                UUID.randomUUID(),
                timestamp,
                "trace-it-ticker",
                symbol,
                new BigDecimal("65000.00"),
                new BigDecimal("1500.00"),
                new BigDecimal("2.36"),
                new BigDecimal("66000.00"),
                new BigDecimal("63500.00"),
                new BigDecimal("10000.5"),
                new BigDecimal("650032500.00"));
    }
}
