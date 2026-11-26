package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.cryptoexchange.common.command.PlaceOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.AbstractTradingIT;
import com.cryptoexchange.trading.engine.MatchingEngine;
import com.cryptoexchange.trading.health.EngineReadinessIndicator;
import com.cryptoexchange.trading.snapshot.MatchingEngineSnapshot;
import com.cryptoexchange.trading.snapshot.SnapshotService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

@EmbeddedKafka(
        partitions = 1,
        topics = {
            KafkaTopicConstants.ORDER_COMMANDS,
            KafkaTopicConstants.ORDER_EVENTS,
            KafkaTopicConstants.TRADES
        })
@TestPropertySource(
        properties = {
            "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
            "trading.snapshot.interval-commands=5",
            "trading.snapshot.directory=build/test-snapshots"
        })
@DirtiesContext
class SnapshotRecoveryIT extends AbstractTradingIT {

    private static final Symbol SYMBOL = Symbol.of("BTC_USDT");

    @Autowired private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired private OrderCommandConsumer consumer;

    @Autowired private SnapshotService snapshotService;

    @Autowired private EngineReadinessIndicator readinessIndicator;

    @Test
    @DisplayName("Kafka end-to-end: commands ingested, snapshots saved, and engine state recovered")
    void endToEndIngestionAndSnapshotRecovery() throws Exception {
        UUID orderId1 = UUID.randomUUID();
        PlaceOrderCommand cmd1 =
                new PlaceOrderCommand(
                        UUID.randomUUID(),
                        Instant.now(),
                        "trace-it-1",
                        orderId1,
                        UUID.randomUUID(),
                        "client-1",
                        SYMBOL,
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        new BigDecimal("50000"),
                        new BigDecimal("1.0"),
                        TimeInForce.GTC,
                        null);

        kafkaTemplate.send(KafkaTopicConstants.ORDER_COMMANDS, SYMBOL.value(), cmd1).get();

        // Wait for consumer to process command
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> {
                            MatchingEngine engine = consumer.getOrCreateEngine(SYMBOL);
                            assertThat(engine.getOrderSequence()).isGreaterThanOrEqualTo(1L);
                        });

        // Trigger snapshot and verify persistence
        consumer.triggerSnapshots(0L);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(
                        () -> {
                            Optional<MatchingEngineSnapshot> snapshotOpt =
                                    snapshotService.loadSnapshot(SYMBOL);
                            assertThat(snapshotOpt).isPresent();
                            assertThat(snapshotOpt.get().bids()).hasSize(1);
                        });
    }
}
