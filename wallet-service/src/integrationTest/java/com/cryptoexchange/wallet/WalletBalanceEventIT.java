package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.util.FixedPoint;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.orderbook.Order;
import com.cryptoexchange.trading.orderbook.OrderBook;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.WithdrawRequest;
import com.cryptoexchange.wallet.kafka.BalanceEventPublisher;
import com.cryptoexchange.wallet.service.SettlementService;
import com.cryptoexchange.wallet.service.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
@DirtiesContext
class WalletBalanceEventIT {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");
    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(TIMESCALE_IMAGE)
                    .withDatabaseName("wallet_db")
                    .withUsername("crypto_admin")
                    .withPassword("crypto_secret");
    private static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    @Autowired private WalletService wallet;
    @Autowired private SettlementService settlement;
    @Autowired private ObjectMapper mapper;
    @Autowired private TransactionTemplate transactionTemplate;

    @DynamicPropertySource
    static void configureContainers(DynamicPropertyRegistry registry) throws Exception {
        POSTGRES.start();
        KAFKA.start();
        try (Admin admin =
                Admin.create(
                        Map.of(
                                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                                KAFKA.getBootstrapServers()))) {
            admin.createTopics(
                            List.of(new NewTopic(KafkaTopicConstants.BALANCE_EVENTS, 1, (short) 1)))
                    .all()
                    .get(15, TimeUnit.SECONDS);
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @AfterAll
    static void stopContainers() {
        KAFKA.stop();
        POSTGRES.stop();
    }

    @Test
    void
            publishesAuthoritativePostCommitBalanceEventsForAllUserMutationsAndSkipsReplaysAndTreasury()
                    throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID buyOrder = UUID.randomUUID();
        UUID sellOrder = UUID.randomUUID();
        UUID cancelOrder = UUID.randomUUID();

        try (KafkaConsumer<String, String> consumer = consumer()) {
            consumer.subscribe(List.of(KafkaTopicConstants.BALANCE_EVENTS));
            consumer.poll(Duration.ofMillis(200));

            // 1. Deposit (+ idempotent replay skipped)
            wallet.deposit(buyer, new DepositRequest("USDT", new BigDecimal("500"), "dep-1"));
            wallet.deposit(buyer, new DepositRequest("USDT", new BigDecimal("500"), "dep-1"));
            wallet.deposit(seller, new DepositRequest("BTC", new BigDecimal("2"), "dep-2"));

            // 2. Withdraw (+ idempotent replay skipped)
            wallet.withdraw(buyer, new WithdrawRequest("USDT", new BigDecimal("100")), "wd-idem-1");
            wallet.withdraw(buyer, new WithdrawRequest("USDT", new BigDecimal("100")), "wd-idem-1");

            // 3. Reserve (+ idempotent replay skipped)
            wallet.reserve(
                    new ReserveBalanceRequest(
                            buyer, buyOrder, Asset.of("USDT"), new BigDecimal("120")));
            wallet.reserve(
                    new ReserveBalanceRequest(
                            buyer, buyOrder, Asset.of("USDT"), new BigDecimal("120")));
            wallet.reserve(
                    new ReserveBalanceRequest(
                            seller, sellOrder, Asset.of("BTC"), new BigDecimal("1")));

            // 4. Sync release (+ idempotent replay skipped)
            wallet.reserve(
                    new ReserveBalanceRequest(
                            buyer, cancelOrder, Asset.of("USDT"), new BigDecimal("50")));
            wallet.release(
                    new ReleaseBalanceRequest(
                            buyer, cancelOrder, Asset.of("USDT"), new BigDecimal("50")));
            wallet.release(
                    new ReleaseBalanceRequest(
                            buyer, cancelOrder, Asset.of("USDT"), new BigDecimal("50")));

            // 5. Trade settlement (must emit buyer & seller events, NEVER treasury)
            MatchingEngine engine = new MatchingEngine(SYMBOL, new OrderBook(SYMBOL));
            engine.processOrder(limit(1, sellOrder, seller, OrderSide.SELL, "100"));
            TradeExecutedEvent trade =
                    engine.processOrder(limit(2, buyOrder, buyer, OrderSide.BUY, "120"))
                            .trades()
                            .getFirst();
            settlement.settle(trade);
            // Replay must NOT publish again
            settlement.settle(trade);

            // 6. Order termination release
            UUID termOrder = UUID.randomUUID();
            wallet.reserve(
                    new ReserveBalanceRequest(
                            buyer, termOrder, Asset.of("USDT"), new BigDecimal("30")));
            settlement.terminate(
                    new OrderCancelledEvent(
                            UUID.randomUUID(),
                            Instant.now(),
                            null,
                            termOrder,
                            buyer,
                            SYMBOL,
                            OrderSide.BUY,
                            new BigDecimal("30"),
                            BigDecimal.ONE,
                            new BigDecimal("30"),
                            CancellationReason.USER_REQUESTED,
                            BigDecimal.ZERO));

            // 7. Rolled-back transaction must NOT emit any balance event
            transactionTemplate.executeWithoutResult(
                    status -> {
                        wallet.deposit(
                                buyer,
                                new DepositRequest("USDT", new BigDecimal("999"), "dep-rollback"));
                        status.setRollbackOnly();
                    });

            List<BalanceUpdatedEvent> events = pollAll(consumer, 11);
            assertThat(events).hasSize(11);
            assertThat(events)
                    .noneMatch(e -> e.userId().equals(BalanceEventPublisher.TREASURY_USER_ID));
            assertThat(events)
                    .noneMatch(
                            e ->
                                    e.userId().equals(buyer)
                                            && e.reason() == BalanceUpdateReason.DEPOSIT
                                            && e.balances().stream()
                                                    .anyMatch(
                                                            snap ->
                                                                    snap.available()
                                                                                    .compareTo(
                                                                                            new BigDecimal(
                                                                                                    "1499"))
                                                                            == 0));

            // Verify trade settlement event for buyer contains both USDT and BTC atomically
            BalanceUpdatedEvent buyerSettlement =
                    events.stream()
                            .filter(
                                    e ->
                                            e.userId().equals(buyer)
                                                    && e.reason()
                                                            == BalanceUpdateReason.TRADE_SETTLEMENT)
                            .findFirst()
                            .orElseThrow();
            assertThat(buyerSettlement.referenceId()).isEqualTo(trade.tradeId().toString());
            assertThat(buyerSettlement.balances()).hasSize(2);
            assertThat(buyerSettlement.balances())
                    .anySatisfy(
                            snap -> {
                                assertThat(snap.asset().code()).isEqualTo("USDT");
                                assertThat(snap.locked()).isEqualByComparingTo("0");
                            })
                    .anySatisfy(
                            snap -> {
                                assertThat(snap.asset().code()).isEqualTo("BTC");
                                assertThat(snap.available()).isEqualByComparingTo("0.999");
                            });

            assertThat(events)
                    .anyMatch(
                            e ->
                                    e.userId().equals(buyer)
                                            && e.reason() == BalanceUpdateReason.DEPOSIT)
                    .anyMatch(
                            e ->
                                    e.userId().equals(buyer)
                                            && e.reason() == BalanceUpdateReason.WITHDRAWAL)
                    .anyMatch(
                            e ->
                                    e.userId().equals(buyer)
                                            && e.reason() == BalanceUpdateReason.ORDER_RESERVE)
                    .anyMatch(
                            e ->
                                    e.userId().equals(buyer)
                                            && e.reason() == BalanceUpdateReason.ORDER_RELEASE)
                    .anyMatch(
                            e ->
                                    e.userId().equals(buyer)
                                            && e.reason()
                                                    == BalanceUpdateReason
                                                            .ORDER_TERMINATION_RELEASE);
        }
    }

    private List<BalanceUpdatedEvent> pollAll(
            KafkaConsumer<String, String> consumer, int expectedCount) throws Exception {
        List<BalanceUpdatedEvent> collected = new ArrayList<>();
        long deadlineNanos = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (collected.size() < expectedCount && System.nanoTime() < deadlineNanos) {
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
            for (ConsumerRecord<String, String> record : records) {
                collected.add(mapper.readValue(record.value(), BalanceUpdatedEvent.class));
            }
        }
        return collected;
    }

    private static KafkaConsumer<String, String> consumer() {
        return new KafkaConsumer<>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG, "wallet-balance-it-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                                StringDeserializer.class.getName(),
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                                StringDeserializer.class.getName()));
    }

    private static Order limit(long seq, UUID id, UUID user, OrderSide side, String price) {
        return new Order(
                seq,
                id,
                user,
                SYMBOL,
                side,
                FixedPoint.fromBigDecimal(new BigDecimal(price)),
                FixedPoint.SCALE,
                System.currentTimeMillis());
    }
}
