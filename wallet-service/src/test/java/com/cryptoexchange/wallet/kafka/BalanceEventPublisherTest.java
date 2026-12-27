package com.cryptoexchange.wallet.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.wallet.domain.Balance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class BalanceEventPublisherTest {

    @Mock private KafkaTemplate<String, String> kafkaTemplate;

    private ObjectMapper objectMapper;
    private SimpleMeterRegistry meterRegistry;
    private BalanceEventPublisher publisher;

    @BeforeEach
    void setUp() {
        objectMapper =
                new ObjectMapper()
                        .registerModule(new JavaTimeModule())
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        meterRegistry = new SimpleMeterRegistry();
        publisher =
                new BalanceEventPublisher(kafkaTemplate, objectMapper, Optional.of(meterRegistry));
    }

    @Test
    @DisplayName("Deduplicates repeated asset updates and keeps final snapshot per asset")
    void deduplicatesLatestSnapshotPerAsset() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-26T05:00:00Z");
        when(kafkaTemplate.send(eq(KafkaTopicConstants.BALANCE_EVENTS), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        Balance firstUsdt = balance(userId, "USDT", "1000.00000000", "500.00000000");
        Balance finalUsdt = balance(userId, "USDT", "1050.00000000", "0.00000000");
        Balance btc = balance(userId, "BTC", "0.50000000", "0.00000000");

        publisher.publishGroupedAfterCommit(
                BalanceUpdateReason.TRADE_SETTLEMENT,
                "trade-1",
                List.of(
                        firstUsdt,
                        balance(
                                BalanceEventPublisher.TREASURY_USER_ID,
                                "BTC",
                                "1.00000000",
                                "0.00000000"),
                        finalUsdt,
                        btc),
                now);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate)
                .send(
                        eq(KafkaTopicConstants.BALANCE_EVENTS),
                        eq(userId.toString()),
                        payloadCaptor.capture());

        BalanceUpdatedEvent sent =
                objectMapper.readValue(payloadCaptor.getValue(), BalanceUpdatedEvent.class);
        assertThat(sent.userId()).isEqualTo(userId);
        assertThat(sent.reason()).isEqualTo(BalanceUpdateReason.TRADE_SETTLEMENT);
        assertThat(sent.referenceId()).isEqualTo("trade-1");
        assertThat(sent.balances()).hasSize(2);
        assertThat(sent.balances().get(0).asset().code()).isEqualTo("USDT");
        assertThat(sent.balances().get(0).available()).isEqualByComparingTo("1050.00000000");
        assertThat(sent.balances().get(0).locked()).isEqualByComparingTo("0.00000000");
        assertThat(sent.balances().get(0).total()).isEqualByComparingTo("1050.00000000");
        assertThat(sent.balances().get(1).asset().code()).isEqualTo("BTC");
        assertThat(meterRegistry.get("wallet.balance-events.published").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("Skips treasury accounts and empty balance lists")
    void skipsTreasuryAndEmptyLists() {
        publisher.publishAfterCommit(
                BalanceEventPublisher.TREASURY_USER_ID,
                BalanceUpdateReason.TRADE_SETTLEMENT,
                "trade-1",
                List.of(
                        balance(
                                BalanceEventPublisher.TREASURY_USER_ID,
                                "USDT",
                                "5.00000000",
                                "0.00000000")),
                Instant.now());
        publisher.publishAfterCommit(
                UUID.randomUUID(), BalanceUpdateReason.DEPOSIT, "tx-1", List.of(), Instant.now());

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Publishes only after transaction commit and suppresses on rollback")
    void defersUntilAfterCommitAndSkipsOnRollback() {
        UUID userId = UUID.randomUUID();
        Balance usdt = balance(userId, "USDT", "100.00000000", "0.00000000");
        when(kafkaTemplate.send(eq(KafkaTopicConstants.BALANCE_EVENTS), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publishAfterCommit(
                    userId,
                    BalanceUpdateReason.DEPOSIT,
                    "tx-rollback",
                    List.of(usdt),
                    Instant.now());
            verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
            for (TransactionSynchronization sync :
                    TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publishAfterCommit(
                    userId, BalanceUpdateReason.DEPOSIT, "tx-commit", List.of(usdt), Instant.now());
            verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
            for (TransactionSynchronization sync :
                    TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(kafkaTemplate)
                    .send(
                            eq(KafkaTopicConstants.BALANCE_EVENTS),
                            eq(userId.toString()),
                            anyString());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("Swallows async and sync Kafka failures and increments failure metric")
    void handlesKafkaFailuresGracefully() {
        UUID userId = UUID.randomUUID();
        Balance usdt = balance(userId, "USDT", "100.00000000", "0.00000000");

        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker down"));
        when(kafkaTemplate.send(eq(KafkaTopicConstants.BALANCE_EVENTS), anyString(), anyString()))
                .thenReturn(failed);

        publisher.publishAfterCommit(
                userId, BalanceUpdateReason.WITHDRAWAL, "tx-fail", List.of(usdt), Instant.now());

        when(kafkaTemplate.send(eq(KafkaTopicConstants.BALANCE_EVENTS), anyString(), anyString()))
                .thenThrow(new RuntimeException("sync failure"));

        publisher.publishAfterCommit(
                userId,
                BalanceUpdateReason.WITHDRAWAL,
                "tx-sync-fail",
                List.of(usdt),
                Instant.now());

        assertThat(meterRegistry.get("wallet.balance-events.failed").counter().count())
                .isEqualTo(2.0);
    }

    @Test
    @DisplayName("Suppresses publication when disabled via configuration")
    void skipsPublishingWhenDisabled() {
        BalanceEventPublisher disabledPublisher =
                new BalanceEventPublisher(
                        kafkaTemplate,
                        objectMapper,
                        Optional.of(meterRegistry),
                        false,
                        Runnable::run);

        disabledPublisher.publishAfterCommit(
                UUID.randomUUID(),
                BalanceUpdateReason.DEPOSIT,
                "tx-disabled",
                List.of(balance(UUID.randomUUID(), "USDT", "10.00000000", "0.00000000")),
                Instant.now());

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Handles executor saturation gracefully without throwing")
    void handlesRejectedExecutionGracefully() {
        BalanceEventPublisher saturatedPublisher =
                new BalanceEventPublisher(
                        kafkaTemplate,
                        objectMapper,
                        Optional.of(meterRegistry),
                        true,
                        command -> {
                            throw new RejectedExecutionException("queue full");
                        });
        UUID userId = UUID.randomUUID();

        saturatedPublisher.publishAfterCommit(
                userId,
                BalanceUpdateReason.DEPOSIT,
                "tx-saturated",
                List.of(balance(userId, "USDT", "10.00000000", "0.00000000")),
                Instant.now());

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
        assertThat(meterRegistry.get("wallet.balance-events.failed").counter().count())
                .isEqualTo(1.0);
    }

    private static Balance balance(UUID userId, String asset, String available, String locked) {
        Instant now = Instant.parse("2026-12-26T05:00:00Z");
        return new Balance(
                UUID.randomUUID(),
                userId,
                asset,
                new BigDecimal(available),
                new BigDecimal(locked),
                1L,
                now,
                now);
    }
}
