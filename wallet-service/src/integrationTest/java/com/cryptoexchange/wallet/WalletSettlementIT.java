package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.event.DomainEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.service.SettlementService;
import com.cryptoexchange.wallet.service.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@DirtiesContext
class WalletSettlementIT extends AbstractWalletIT {

    private static final int PARTITIONS = 2;
    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    @Autowired private WalletService wallet;
    @Autowired private SettlementService settlement;
    @Autowired private ObjectMapper mapper;
    @Autowired private MeterRegistry meterRegistry;

    @DynamicPropertySource
    static void configureKafka(DynamicPropertyRegistry registry) throws Exception {
        KAFKA.start();
        try (Admin admin = kafkaAdmin()) {
            admin.createTopics(
                            List.of(
                                    new NewTopic(KafkaTopicConstants.TRADES, PARTITIONS, (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.dltTopic(
                                                    KafkaTopicConstants.TRADES),
                                            PARTITIONS,
                                            (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.ORDER_EVENTS,
                                            PARTITIONS,
                                            (short) 1),
                                    new NewTopic(
                                            KafkaTopicConstants.dltTopic(
                                                    KafkaTopicConstants.ORDER_EVENTS),
                                            PARTITIONS,
                                            (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        }
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.listener.auto-startup", () -> true);
        registry.add("spring.kafka.listener.concurrency", () -> PARTITIONS);
    }

    @AfterAll
    static void stopKafka() {
        KAFKA.stop();
    }

    @Test
    void settlesCrossingOrdersAndReleasesPriceImprovementExactlyOnce() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        UUID sellOrder = UUID.randomUUID();
        UUID buyOrder = UUID.randomUUID();

        fundOrder(seller, sellOrder, "BTC", "1");
        fundOrder(buyer, buyOrder, "USDT", "120");
        MatchingEngine engine = new MatchingEngine(SYMBOL, new OrderBook(SYMBOL));
        assertThat(engine.processOrder(limit(1, sellOrder, seller, OrderSide.SELL, "100")).trades())
                .isEmpty();
        TradeExecutedEvent trade =
                engine.processOrder(limit(2, buyOrder, buyer, OrderSide.BUY, "120"))
                        .trades()
                        .getFirst();
        try (KafkaProducer<String, String> producer = producer()) {
            send(producer, KafkaTopicConstants.TRADES, trade);
            awaitHandled(send(producer, KafkaTopicConstants.TRADES, trade));
        }
        assertBalance(buyer, "BTC", "0.999", "0");
        assertBalance(buyer, "USDT", "20", "0");
        assertBalance(seller, "BTC", "0", "0");
        assertBalance(seller, "USDT", "99.9", "0");
        assertBalance(new UUID(0, 0), "BTC", "0.001", "0");
        assertBalance(new UUID(0, 0), "USDT", "0.1", "0");
        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT entry_type FROM ledger_entries WHERE source_id = ?",
                                String.class,
                                trade.tradeId().toString()))
                .containsExactlyInAnyOrder(
                        "HOLD_CONSUME",
                        "HOLD_CONSUME",
                        "TRADE_CREDIT",
                        "TRADE_CREDIT",
                        "FEE_DEBIT",
                        "FEE_DEBIT",
                        "FEE_CREDIT",
                        "FEE_CREDIT");
    }

    @Test
    void releasesOnlyThisOrdersHoldWhenMarketOrderFills() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID buyOrder = UUID.randomUUID();
        UUID sellOrder = UUID.randomUUID();
        fundOrder(buyer, buyOrder, "USDT", "115");
        fundOrder(buyer, UUID.randomUUID(), "USDT", "200");
        fundOrder(seller, sellOrder, "BTC", "1");

        MatchingEngine engine = new MatchingEngine(SYMBOL, new OrderBook(SYMBOL), 100);
        engine.processOrder(limit(1, sellOrder, seller, OrderSide.SELL, "100"));
        Order buy =
                Order.market(
                        2,
                        buyOrder,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        FixedPoint.SCALE,
                        System.currentTimeMillis());
        TradeExecutedEvent trade = engine.processOrder(buy).trades().getFirst();
        try (KafkaProducer<String, String> producer = producer()) {
            awaitHandled(send(producer, KafkaTopicConstants.TRADES, trade));
        }
        assertBalance(buyer, "USDT", "15", "200");
        assertBalance(buyer, "BTC", "0.999", "0");
    }

    @Test
    void waitsForOutstandingMarketFillWhenExpirationArrivesFirst() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID buyOrder = UUID.randomUUID();
        UUID sellOrder = UUID.randomUUID();
        fundOrder(buyer, buyOrder, "USDT", "230");
        fundOrder(seller, sellOrder, "BTC", "1");
        MatchingEngine engine = new MatchingEngine(SYMBOL, new OrderBook(SYMBOL), 200);
        engine.processOrder(limit(1, sellOrder, seller, OrderSide.SELL, "100"));
        Order buy =
                Order.market(
                        2,
                        buyOrder,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        2 * FixedPoint.SCALE,
                        System.currentTimeMillis());
        TradeExecutedEvent trade = engine.processOrder(buy).trades().getFirst();
        OrderExpiredEvent expiration =
                new OrderExpiredEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        null,
                        buyOrder,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        null,
                        BigDecimal.ONE,
                        null,
                        BigDecimal.ONE);

        try (KafkaProducer<String, String> producer = producer()) {
            awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, expiration));
            assertBalance(buyer, "USDT", "0", "230");
            ReleaseBalanceRequest release =
                    new ReleaseBalanceRequest(buyer, buyOrder, "USDT", new BigDecimal("230"));
            assertThatThrownBy(() -> wallet.release(release))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            ex ->
                                    assertThat(ex.getErrorCode())
                                            .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
            awaitHandled(send(producer, KafkaTopicConstants.TRADES, trade));
        }
        assertBalance(buyer, "USDT", "130", "0");
        assertBalance(buyer, "BTC", "0.999", "0");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void settlesTwoPartialFillsAndCancellationInEitherTopicOrder(boolean cancelFirst)
            throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID buyOrder = UUID.randomUUID();
        UUID firstSell = UUID.randomUUID();
        UUID secondSell = UUID.randomUUID();

        fundOrder(buyer, buyOrder, "USDT", "360");
        fundOrder(buyer, UUID.randomUUID(), "USDT", "200");
        fundOrder(seller, firstSell, "BTC", "1");
        fundOrder(seller, secondSell, "BTC", "1");

        MatchingEngine engine = new MatchingEngine(SYMBOL, new OrderBook(SYMBOL));
        engine.processOrder(limit(1, firstSell, seller, OrderSide.SELL, "100"));
        engine.processOrder(limit(2, secondSell, seller, OrderSide.SELL, "110"));
        Order buy =
                new Order(
                        3,
                        buyOrder,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        120 * FixedPoint.SCALE,
                        3 * FixedPoint.SCALE,
                        System.currentTimeMillis());
        List<TradeExecutedEvent> trades = engine.processOrder(buy).trades();
        assertThat(trades).hasSize(2);

        OrderCancelledEvent cancellation =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        null,
                        buyOrder,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        new BigDecimal("120"),
                        BigDecimal.ONE,
                        new BigDecimal("120"),
                        CancellationReason.USER_REQUESTED,
                        new BigDecimal("2"));

        try (KafkaProducer<String, String> producer = producer()) {
            if (cancelFirst) {
                awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, cancellation));
                assertBalance(buyer, "USDT", "0", "560");
            }
            awaitHandled(send(producer, KafkaTopicConstants.TRADES, trades.getFirst()));
            assertBalance(buyer, "USDT", "20", "440");
            awaitHandled(send(producer, KafkaTopicConstants.TRADES, trades.getLast()));
            if (!cancelFirst) {
                assertBalance(buyer, "USDT", "30", "320");
                awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, cancellation));
            }
            awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, cancellation));
        }
        assertBalance(buyer, "USDT", "150", "200");
        assertBalance(buyer, "BTC", "1.998", "0");
        assertBalance(seller, "BTC", "0", "0");
        assertBalance(seller, "USDT", "209.79", "0");
        assertBalance(new UUID(0, 0), "BTC", "0.002", "0");
        assertBalance(new UUID(0, 0), "USDT", "0.21", "0");
    }

    @Test
    void releasesCancelledSellHoldWithoutTouchingAnotherOrdersReservation() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID cancelled = UUID.randomUUID();
        fundOrder(seller, cancelled, "BTC", "1");
        fundOrder(seller, UUID.randomUUID(), "BTC", "2");
        OrderCancelledEvent cancellation =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        null,
                        cancelled,
                        seller,
                        SYMBOL,
                        OrderSide.SELL,
                        new BigDecimal("100"),
                        BigDecimal.ONE,
                        null,
                        CancellationReason.USER_REQUESTED,
                        BigDecimal.ZERO);
        try (KafkaProducer<String, String> producer = producer()) {
            awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, cancellation));
        }
        assertBalance(seller, "BTC", "1", "2");
    }

    @Test
    void releasesRejectedOrderHoldExactlyOnce() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        fundOrder(buyer, order, "USDT", "10.00000001");
        fundOrder(buyer, UUID.randomUUID(), "USDT", "20");
        OrderRejectedEvent rejected =
                new OrderRejectedEvent(
                        UUID.randomUUID(),
                        Instant.parse("2026-01-01T00:00:00Z"),
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        new BigDecimal("100.00000001"),
                        new BigDecimal("0.1"),
                        BigDecimal.TEN,
                        ErrorCode.INVALID_INPUT,
                        "FOK order rejected: insufficient opposing liquidity");

        try (KafkaProducer<String, String> producer = producer()) {
            send(producer, KafkaTopicConstants.ORDER_EVENTS, rejected);
            awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, rejected));
        }

        assertBalance(buyer, "USDT", "10.00000001", "20");
        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT entry_type FROM ledger_entries WHERE source_id = ? ORDER BY created_at",
                                String.class,
                                order.toString()))
                .containsExactly("HOLD_PLACE", "HOLD_RELEASE");
    }

    @Test
    void blocksInternalReleaseWhenLegacyQuoteRoundsToZero() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        fundOrder(buyer, order, "USDT", "0.00000002");
        OrderCancelledEvent cancelled =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        new BigDecimal("0.4"),
                        new BigDecimal("0.00000001"),
                        BigDecimal.ZERO,
                        CancellationReason.USER_REQUESTED);
        try (KafkaProducer<String, String> producer = producer()) {
            awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, cancelled));
        }

        assertThatThrownBy(
                        () ->
                                wallet.release(
                                        new ReleaseBalanceRequest(
                                                buyer,
                                                order,
                                                "USDT",
                                                new BigDecimal("0.00000002"))))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex ->
                                assertThat(ex.getErrorCode())
                                        .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertBalance(buyer, "USDT", "0", "0.00000002");
    }

    @Test
    void releasesRoundingResidualFromLegacyBuyCancellation() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        fundOrder(buyer, order, "USDT", "10.00000001");
        OrderCancelledEvent cancelled =
                new OrderCancelledEvent(
                        UUID.randomUUID(),
                        Instant.now(),
                        null,
                        order,
                        buyer,
                        SYMBOL,
                        OrderSide.BUY,
                        new BigDecimal("100.00000001"),
                        new BigDecimal("0.1"),
                        BigDecimal.TEN,
                        CancellationReason.USER_REQUESTED);
        try (KafkaProducer<String, String> producer = producer()) {
            awaitHandled(send(producer, KafkaTopicConstants.ORDER_EVENTS, cancelled));
        }
        assertBalance(buyer, "USDT", "10.00000001", "0");
    }

    @Test
    void rollsBackBothParticipantsAndEventClaimWhenOneReservationIsTooSmall() {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID sellOrder = UUID.randomUUID();
        UUID buyOrder = UUID.randomUUID();
        fundOrder(buyer, buyOrder, "USDT", "100");
        fundOrder(seller, sellOrder, "BTC", "0.5");
        fundOrder(seller, UUID.randomUUID(), "BTC", "2");

        MatchingEngine engine = new MatchingEngine(SYMBOL, new OrderBook(SYMBOL), 300);
        engine.processOrder(limit(1, sellOrder, seller, OrderSide.SELL, "100"));
        TradeExecutedEvent trade =
                engine.processOrder(limit(2, buyOrder, buyer, OrderSide.BUY, "100"))
                        .trades()
                        .getFirst();

        assertThatThrownBy(() -> settlement.settle(trade))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Trade exceeds reservation");
        assertBalance(buyer, "USDT", "0", "100");
        assertBalance(seller, "BTC", "0", "2.5");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM ledger_entries WHERE source_id = ?",
                                Integer.class,
                                trade.tradeId().toString()))
                .isZero();
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM processed_events WHERE event_id = ?",
                                Integer.class,
                                trade.eventId().toString()))
                .isZero();
    }

    @Test
    void routesMalformedNonUtf8PayloadImmediatelyToDltWithHeadersAndMetric() throws Exception {
        byte[] poisonBytes = new byte[] {(byte) 0xff, (byte) 0xfe, '{', 'x'};
        RecordMetadata sent;
        try (KafkaProducer<String, byte[]> rawProducer =
                new KafkaProducer<>(
                        Map.of(
                                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                KAFKA.getBootstrapServers()),
                        new StringSerializer(),
                        new ByteArraySerializer())) {
            sent =
                    rawProducer
                            .send(
                                    new ProducerRecord<>(
                                            KafkaTopicConstants.TRADES,
                                            SYMBOL.value(),
                                            poisonBytes))
                            .get(10, TimeUnit.SECONDS);
        }

        awaitHandled(sent);

        try (KafkaConsumer<String, byte[]> deadLetters =
                new KafkaConsumer<>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                        KAFKA.getBootstrapServers(),
                                ConsumerConfig.GROUP_ID_CONFIG, "wallet-settlement-it-dlt",
                                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                        new StringDeserializer(),
                        new ByteArrayDeserializer())) {
            deadLetters.subscribe(
                    List.of(KafkaTopicConstants.dltTopic(KafkaTopicConstants.TRADES)));
            await().pollInSameThread()
                    .atMost(Duration.ofSeconds(10))
                    .untilAsserted(
                            () ->
                                    assertThat(deadLetters.poll(Duration.ofMillis(300)))
                                            .anySatisfy(
                                                    record -> {
                                                        assertThat(record.key())
                                                                .isEqualTo(SYMBOL.value());
                                                        assertThat(record.partition())
                                                                .isEqualTo(sent.partition());
                                                        assertThat(record.value())
                                                                .isEqualTo(poisonBytes);
                                                        assertThat(
                                                                        record.headers()
                                                                                .lastHeader(
                                                                                        KafkaHeaders
                                                                                                .DLT_ORIGINAL_TOPIC))
                                                                .isNotNull();
                                                        assertThat(
                                                                        record.headers()
                                                                                .lastHeader(
                                                                                        KafkaHeaders
                                                                                                .DLT_ORIGINAL_CONSUMER_GROUP))
                                                                .isNotNull();
                                                    }));
        }

        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(
                        () -> {
                            Counter counter =
                                    meterRegistry
                                            .find("kafka.dlt.published")
                                            .tags(
                                                    "topic", KafkaTopicConstants.TRADES,
                                                    "consumer_group",
                                                            SettlementService.CONSUMER_GROUP)
                                            .counter();
                            assertThat(counter).isNotNull();
                            assertThat(counter.count()).isGreaterThanOrEqualTo(1.0);
                        });
    }

    private void fundOrder(UUID user, UUID order, String asset, String amount) {
        BigDecimal value = new BigDecimal(amount);
        wallet.deposit(user, new DepositRequest(asset, value, UUID.randomUUID().toString()));
        wallet.reserve(new ReserveBalanceRequest(user, order, asset, value));
    }

    private static Order limit(long id, UUID order, UUID user, OrderSide side, String price) {
        return new Order(
                id,
                order,
                user,
                SYMBOL,
                side,
                FixedPoint.fromBigDecimal(new BigDecimal(price)),
                FixedPoint.SCALE,
                System.currentTimeMillis());
    }

    private void assertBalance(UUID user, String asset, String available, String locked) {
        var balance = wallet.getBalance(user, asset);
        assertThat(new BigDecimal(balance.available())).isEqualByComparingTo(available);
        assertThat(new BigDecimal(balance.locked())).isEqualByComparingTo(locked);
    }

    private KafkaProducer<String, String> producer() {
        return new KafkaProducer<>(
                Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()),
                new StringSerializer(),
                new StringSerializer());
    }

    private RecordMetadata send(
            KafkaProducer<String, String> producer, String topic, DomainEvent event)
            throws Exception {
        return producer.send(
                        new ProducerRecord<>(
                                topic, SYMBOL.value(), mapper.writeValueAsString(event)))
                .get(10, TimeUnit.SECONDS);
    }

    private static void awaitHandled(RecordMetadata record) {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        try (Admin admin = kafkaAdmin()) {
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(
                            () -> {
                                OffsetAndMetadata offset =
                                        admin.listConsumerGroupOffsets(
                                                        SettlementService.CONSUMER_GROUP)
                                                .partitionsToOffsetAndMetadata()
                                                .get(5, TimeUnit.SECONDS)
                                                .get(partition);
                                assertThat(offset).isNotNull();
                                assertThat(offset.offset()).isGreaterThan(record.offset());
                            });
        }
    }

    private static Admin kafkaAdmin() {
        return Admin.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
    }
}
