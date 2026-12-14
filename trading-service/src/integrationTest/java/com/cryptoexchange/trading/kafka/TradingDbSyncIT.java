package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(
        properties = {
            "trading.outbox.enabled=false",
            "trading.snapshot.enabled=false",
            "trading.kafka.consumer.auto-startup=false",
            "trading.kafka.db-sync.concurrency=1"
        })
@DirtiesContext
@Testcontainers
class TradingDbSyncIT {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final KafkaContainer kafka =
            new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KafkaTemplate<String, Object> producer;
    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Test
    void projectsTradesExactlyOnceAndPreservesCancellationWhenFillsArriveLater() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID buyOrder = insertOrder(buyer, "BTC_USDT", "BUY", "3");
        UUID sellOrder = insertOrder(seller, "BTC_USDT", "SELL", "2");
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        OrderCancelledEvent cancelled =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        now.plusSeconds(2),
                        null,
                        buyOrder,
                        buyer,
                        "BTC_USDT",
                        OrderSide.BUY,
                        new BigDecimal("120"),
                        BigDecimal.ONE,
                        new BigDecimal("120"),
                        CancellationReason.USER_REQUESTED);
        send(KafkaTopicConstants.ORDER_EVENTS, "BTC_USDT", cancelled);
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(column(buyOrder, "status")).isEqualTo("CANCELLED"));

        TradeExecutedEvent first =
                trade(now, "BTC_USDT", 1, "100", "1", buyOrder, buyer, sellOrder, seller);
        TradeExecutedEvent second =
                trade(
                        now.plusSeconds(1),
                        "BTC_USDT",
                        2,
                        "120",
                        "2",
                        buyOrder,
                        buyer,
                        sellOrder,
                        seller);
        send(KafkaTopicConstants.TRADES, "BTC_USDT", first);
        send(KafkaTopicConstants.TRADES, "BTC_USDT", first);
        send(KafkaTopicConstants.TRADES, "BTC_USDT", second);
        send(KafkaTopicConstants.TRADES, "BTC_USDT", second);

        UUID ethBuyer = UUID.randomUUID();
        UUID ethSeller = UUID.randomUUID();
        UUID ethBuyOrder = insertOrder(ethBuyer, "ETH_USDT", "BUY", "3");
        UUID ethSellOrder = insertOrder(ethSeller, "ETH_USDT", "SELL", "2");
        TradeExecutedEvent ethTrade =
                trade(
                        now,
                        "ETH_USDT",
                        1,
                        "10",
                        "1",
                        ethBuyOrder,
                        ethBuyer,
                        ethSellOrder,
                        ethSeller);
        send(KafkaTopicConstants.TRADES, "ETH_USDT", ethTrade);

        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(
                        () -> {
                            assertThat(
                                            jdbc.queryForObject(
                                                    "SELECT count(*) FROM trades WHERE id IN (?, ?, ?)",
                                                    Integer.class,
                                                    first.tradeId(),
                                                    second.tradeId(),
                                                    ethTrade.tradeId()))
                                    .isEqualTo(3);
                            assertThat(
                                            jdbc.queryForObject(
                                                    """
                                                    SELECT count(*) FROM processed_events
                                                    WHERE consumer_group = 'trading-db-sync' AND event_id IN (?, ?, ?, ?)
                                                    """,
                                                    Integer.class,
                                                    cancelled.eventId().toString(),
                                                    first.eventId().toString(),
                                                    second.eventId().toString(),
                                                    ethTrade.eventId().toString()))
                                    .isEqualTo(4);
                            assertThat(column(buyOrder, "status")).isEqualTo("CANCELLED");
                            assertThat(column(buyOrder, "filled_quantity")).isEqualTo("2.00000000");
                            assertThat(column(buyOrder, "filled_quote_quantity"))
                                    .isEqualTo("220.00000000");
                            assertThat(column(buyOrder, "avg_price")).isEqualTo("110.00000000");
                            assertThat(column(buyOrder, "total_fee")).isEqualTo("0.00200000");
                            assertThat(column(buyOrder, "fee_asset")).isEqualTo("BTC");
                            assertThat(column(sellOrder, "status")).isEqualTo("FILLED");
                            assertThat(column(sellOrder, "total_fee")).isEqualTo("0.50000000");
                            assertThat(
                                            jdbc.queryForMap(
                                                    "SELECT * FROM trades WHERE id = ?",
                                                    second.tradeId()))
                                    .containsEntry("buyer_order_id", buyOrder)
                                    .containsEntry("seller_order_id", sellOrder)
                                    .containsEntry("buyer_user_id", buyer)
                                    .containsEntry("seller_user_id", seller)
                                    .containsEntry("maker_side", "SELL")
                                    .containsEntry(
                                            "quote_quantity", new BigDecimal("120.00000000"));
                        });
    }

    @Test
    void appliesOrderLifecycleEvents() throws Exception {
        String symbol = "SOL_USDT";
        UUID user = UUID.randomUUID();
        UUID stopOrder = insertOrder(user, symbol, "BUY", "1");
        UUID rejectedOrder = insertOrder(user, symbol, "BUY", "1");
        BigDecimal price = new BigDecimal("120");
        BigDecimal stopPrice = new BigDecimal("115");
        jdbc.update(
                "UPDATE orders SET type = 'STOP_LIMIT', stop_price = ? WHERE id = ?",
                stopPrice,
                stopOrder);
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        send(
                KafkaTopicConstants.ORDER_EVENTS,
                symbol,
                new OrderAcceptedEvent(
                        UUID.randomUUID(),
                        now,
                        null,
                        stopOrder,
                        user,
                        null,
                        Symbol.of(symbol),
                        OrderSide.BUY,
                        OrderType.STOP_LIMIT,
                        price,
                        BigDecimal.ONE,
                        TimeInForce.GTC,
                        stopPrice,
                        OrderStatus.UNTRIGGERED));
        awaitStatus(stopOrder, "UNTRIGGERED");

        send(
                KafkaTopicConstants.ORDER_EVENTS,
                symbol,
                new OrderTriggeredEvent(
                        UUID.randomUUID(),
                        now.plusSeconds(1),
                        null,
                        stopOrder,
                        user,
                        Symbol.of(symbol),
                        OrderSide.BUY,
                        price,
                        BigDecimal.ONE,
                        stopPrice));
        awaitStatus(stopOrder, "TRIGGERED");

        send(
                KafkaTopicConstants.ORDER_EVENTS,
                symbol,
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        now.plusSeconds(2),
                        null,
                        stopOrder,
                        user,
                        symbol,
                        OrderSide.BUY,
                        price,
                        BigDecimal.ONE,
                        price));
        awaitStatus(stopOrder, "EXPIRED");

        send(
                KafkaTopicConstants.ORDER_EVENTS,
                symbol,
                new OrderRejectedEvent(
                        UUID.randomUUID(),
                        now,
                        null,
                        rejectedOrder,
                        user,
                        symbol,
                        OrderSide.BUY,
                        price,
                        BigDecimal.ONE,
                        price,
                        ErrorCode.INVALID_INPUT,
                        "Insufficient liquidity"));
        awaitStatus(rejectedOrder, "REJECTED");
    }

    @Test
    void rollsBackAFailedTradeAndCanReplayItFromTheDeadLetterTopic() throws Exception {
        String symbol = "SOL_USDT";
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID buyOrder = insertOrder(buyer, symbol, "BUY", "3");
        UUID missingOrder = UUID.randomUUID();
        TradeExecutedEvent event =
                trade(
                        Instant.parse("2026-01-01T00:00:00Z"),
                        symbol,
                        1,
                        "120",
                        "1",
                        buyOrder,
                        buyer,
                        missingOrder,
                        seller);
        send(KafkaTopicConstants.TRADES, symbol, event);

        try (KafkaConsumer<String, byte[]> deadLetters =
                new KafkaConsumer<>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                        kafka.getBootstrapServers(),
                                ConsumerConfig.GROUP_ID_CONFIG, "trading-db-sync-it-dlt",
                                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                        new StringDeserializer(),
                        new ByteArrayDeserializer())) {
            deadLetters.subscribe(
                    List.of(KafkaTopicConstants.dltTopic(KafkaTopicConstants.TRADES)));
            await().pollInSameThread()
                    .atMost(Duration.ofSeconds(20))
                    .untilAsserted(
                            () ->
                                    assertThat(deadLetters.poll(Duration.ofMillis(300)))
                                            .anySatisfy(
                                                    record -> {
                                                        assertThat(record.key()).isEqualTo(symbol);
                                                        assertThat(
                                                                        objectMapper.readValue(
                                                                                record.value(),
                                                                                DomainEvent.class))
                                                                .isEqualTo(event);
                                                    }));
        }

        assertThat(column(buyOrder, "filled_quantity")).isEqualTo("0.00000000");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM trades WHERE id = ?",
                                Integer.class,
                                event.tradeId()))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM processed_events WHERE event_id = ?",
                                Integer.class,
                                event.eventId().toString()))
                .isZero();

        insertOrder(missingOrder, seller, symbol, "SELL", "2");
        send(KafkaTopicConstants.TRADES, symbol, event);
        awaitStatus(buyOrder, "PARTIALLY_FILLED");
        assertThat(column(missingOrder, "filled_quantity")).isEqualTo("1.00000000");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM trades WHERE id = ?",
                                Integer.class,
                                event.tradeId()))
                .isEqualTo(1);
    }

    private void awaitStatus(UUID orderId, String status) {
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(column(orderId, "status")).isEqualTo(status));
    }

    private UUID insertOrder(UUID user, String symbol, String side, String quantity) {
        UUID id = UUID.randomUUID();
        insertOrder(id, user, symbol, side, quantity);
        return id;
    }

    private void insertOrder(UUID id, UUID user, String symbol, String side, String quantity) {
        jdbc.update(
                """
                INSERT INTO orders (id, user_id, symbol, side, type, time_in_force, price, quantity, status)
                VALUES (?, ?, ?, ?, 'LIMIT', 'GTC', 120, ?, 'PENDING_NEW')
                """,
                id,
                user,
                symbol,
                side,
                new BigDecimal(quantity));
    }

    private String column(UUID orderId, String column) {
        Object value = jdbc.queryForMap("SELECT * FROM orders WHERE id = ?", orderId).get(column);
        return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
    }

    private void send(String topic, String symbol, DomainEvent event) throws Exception {
        producer.send(topic, symbol, event).get(10, TimeUnit.SECONDS);
    }

    private static TradeExecutedEvent trade(
            Instant timestamp,
            String symbol,
            long sequence,
            String price,
            String cumulative,
            UUID buyOrder,
            UUID buyer,
            UUID sellOrder,
            UUID seller) {
        BigDecimal filled = new BigDecimal(cumulative);
        TradeParticipant maker =
                new TradeParticipant(
                        sellOrder,
                        seller,
                        OrderSide.SELL,
                        new BigDecimal("0.25"),
                        "USDT",
                        cumulative.equals("2") ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED,
                        filled,
                        new BigDecimal(price),
                        null);
        TradeParticipant taker =
                new TradeParticipant(
                        buyOrder,
                        buyer,
                        OrderSide.BUY,
                        new BigDecimal("0.001"),
                        symbol.substring(0, 3),
                        OrderStatus.PARTIALLY_FILLED,
                        filled,
                        new BigDecimal("120"),
                        null);
        return new TradeExecutedEvent(
                UUID.randomUUID(),
                timestamp,
                null,
                UUID.randomUUID(),
                symbol,
                new BigDecimal(price),
                BigDecimal.ONE,
                sequence,
                maker,
                taker);
    }
}
