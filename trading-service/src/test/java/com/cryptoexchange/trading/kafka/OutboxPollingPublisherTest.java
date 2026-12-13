package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.trading.config.OutboxProperties;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.domain.OutboxEventStatus;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class OutboxPollingPublisherTest {

    private static final Instant BASE_TIME = Instant.parse("2026-12-13T09:00:00Z");

    @Mock private OutboxEventRepository repository;
    @Mock private OutboxKafkaSender sender;
    @Mock private TransactionTemplate transactionTemplate;

    private SimpleMeterRegistry meterRegistry;
    private MutableClock clock;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        clock = new MutableClock(BASE_TIME);
        lenient()
                .when(transactionTemplate.execute(any()))
                .thenAnswer(
                        invocation -> {
                            TransactionCallback<?> callback = invocation.getArgument(0);
                            return callback.doInTransaction(null);
                        });
    }

    @Test
    @DisplayName(
            "pollAndPublish publishes pending events in order, marks PUBLISHED, and records metrics")
    void publishesPendingEventsInOrderAndRecordsMetrics() throws Exception {
        OutboxProperties props = propertiesWith(true, 50, 10, 3);
        OutboxPollingPublisher publisher = createPublisher(props);

        OutboxEvent first = newEvent(BASE_TIME.minusMillis(250));
        OutboxEvent second = newEvent(BASE_TIME.minusMillis(100));
        when(repository.findPendingForUpdateSkipLocked(50)).thenReturn(List.of(first, second));

        publisher.pollAndPublish();

        InOrder inOrder = Mockito.inOrder(sender);
        inOrder.verify(sender).send(eq(first), eq(props.sendTimeout()));
        inOrder.verify(sender).send(eq(second), eq(props.sendTimeout()));

        assertThat(first.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(first.getPublishedAt()).isEqualTo(BASE_TIME);
        assertThat(second.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(second.getPublishedAt()).isEqualTo(BASE_TIME);

        verify(repository).save(first);
        verify(repository).save(second);

        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.outbox.published",
                                        "topic",
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        "event_type",
                                        "PLACE_ORDER")
                                .count())
                .isEqualTo(2.0);
        assertThat(
                        meterRegistry
                                .timer(
                                        "trading.outbox.publish.latency",
                                        "topic",
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        "event_type",
                                        "PLACE_ORDER")
                                .count())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("pollAndPublish drains consecutive full batches up to maxBatchesPerTick")
    void drainsFullBatchesUpToMaxCap() throws Exception {
        OutboxProperties props = propertiesWith(true, 2, 2, 3);
        OutboxPollingPublisher publisher = createPublisher(props);

        when(repository.findPendingForUpdateSkipLocked(2))
                .thenReturn(List.of(newEvent(BASE_TIME), newEvent(BASE_TIME)))
                .thenReturn(List.of(newEvent(BASE_TIME), newEvent(BASE_TIME)))
                .thenReturn(List.of(newEvent(BASE_TIME)));

        publisher.pollAndPublish();

        verify(repository, times(2)).findPendingForUpdateSkipLocked(2);
        verify(sender, times(4)).send(any(), eq(props.sendTimeout()));
    }

    @Test
    @DisplayName(
            "transient failure stops batch to preserve ordering and applies exponential backoff")
    void transientFailureStopsBatchAndAppliesExponentialBackoff() throws Exception {
        OutboxProperties props = propertiesWith(true, 50, 10, 5);
        OutboxPollingPublisher publisher = createPublisher(props);

        OutboxEvent first = newEvent(BASE_TIME);
        OutboxEvent second = newEvent(BASE_TIME);
        when(repository.findPendingForUpdateSkipLocked(50)).thenReturn(List.of(first, second));
        doThrow(new TimeoutException("broker unreachable"))
                .when(sender)
                .send(eq(first), eq(props.sendTimeout()));

        // Tick 1: fails -> retry_count=1, backoff 1s
        publisher.pollAndPublish();

        assertThat(first.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(first.getRetryCount()).isEqualTo(1);
        assertThat(second.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(second.getRetryCount()).isZero();
        verify(sender, never()).send(eq(second), any());
        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.outbox.retry",
                                        "topic",
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        "event_type",
                                        "PLACE_ORDER")
                                .count())
                .isEqualTo(1.0);

        // Before 1s backoff expires: skipped completely
        clock.advance(Duration.ofMillis(500));
        publisher.pollAndPublish();
        verify(repository, times(1)).findPendingForUpdateSkipLocked(50);

        // After 1s backoff expires: retries, fails again -> retry_count=2, backoff 2s
        clock.advance(Duration.ofMillis(500));
        publisher.pollAndPublish();
        assertThat(first.getRetryCount()).isEqualTo(2);
        verify(repository, times(2)).findPendingForUpdateSkipLocked(50);

        // 1.5s later (still inside 2s backoff): skipped
        clock.advance(Duration.ofMillis(1500));
        publisher.pollAndPublish();
        verify(repository, times(2)).findPendingForUpdateSkipLocked(50);

        // After full 2s backoff: succeeds and resets backoff
        clock.advance(Duration.ofMillis(500));
        doNothing().when(sender).send(any(), eq(props.sendTimeout()));
        publisher.pollAndPublish();

        assertThat(first.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(second.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);

        // Next tick runs immediately without backoff
        when(repository.findPendingForUpdateSkipLocked(50)).thenReturn(List.of());
        publisher.pollAndPublish();
        verify(repository, times(4)).findPendingForUpdateSkipLocked(50);
    }

    @Test
    @DisplayName("transient failure reaching maxRetries marks event FAILED")
    void marksEventFailedWhenMaxRetriesReached() throws Exception {
        OutboxProperties props = propertiesWith(true, 50, 10, 2);
        OutboxPollingPublisher publisher = createPublisher(props);

        OutboxEvent event = newEvent(BASE_TIME);
        event.incrementRetryCount(); // already at 1; next failure reaches maxRetries=2
        when(repository.findPendingForUpdateSkipLocked(50)).thenReturn(List.of(event));
        doThrow(new ExecutionException(new TimeoutException("timeout")))
                .when(sender)
                .send(eq(event), eq(props.sendTimeout()));

        publisher.pollAndPublish();

        assertThat(event.getRetryCount()).isEqualTo(2);
        assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        verify(repository).save(event);
        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.outbox.failed",
                                        "topic",
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        "event_type",
                                        "PLACE_ORDER",
                                        "reason",
                                        "max_retries_exceeded")
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName(
            "non-retryable poison pills are marked FAILED immediately without blocking subsequent events")
    void isolatesPoisonPillsWithoutBlockingBatch() throws Exception {
        OutboxProperties props = propertiesWith(true, 50, 10, 10);
        OutboxPollingPublisher publisher = createPublisher(props);

        OutboxEvent tooLarge = newEvent(BASE_TIME);
        OutboxEvent badSerialization = newEvent(BASE_TIME);
        OutboxEvent invalidTopic = newEvent(BASE_TIME);
        OutboxEvent validEvent = newEvent(BASE_TIME);

        when(repository.findPendingForUpdateSkipLocked(50))
                .thenReturn(List.of(tooLarge, badSerialization, invalidTopic, validEvent));
        doThrow(new ExecutionException(new RecordTooLargeException("too big")))
                .when(sender)
                .send(eq(tooLarge), eq(props.sendTimeout()));
        doThrow(new SerializationException("bad payload"))
                .when(sender)
                .send(eq(badSerialization), eq(props.sendTimeout()));
        doThrow(new ExecutionException(new InvalidTopicException("bad topic")))
                .when(sender)
                .send(eq(invalidTopic), eq(props.sendTimeout()));

        publisher.pollAndPublish();

        assertThat(tooLarge.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(badSerialization.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(invalidTopic.getStatus()).isEqualTo(OutboxEventStatus.FAILED);
        assertThat(validEvent.getStatus()).isEqualTo(OutboxEventStatus.PUBLISHED);
        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.outbox.failed",
                                        "topic",
                                        KafkaTopicConstants.ORDER_COMMANDS,
                                        "event_type",
                                        "PLACE_ORDER",
                                        "reason",
                                        "non_retryable")
                                .count())
                .isEqualTo(3.0);
    }

    @Test
    @DisplayName(
            "InterruptedException restores thread interrupt flag and treats failure as transient")
    void interruptedExceptionRestoresInterruptFlag() throws Exception {
        OutboxProperties props = propertiesWith(true, 50, 10, 5);
        OutboxPollingPublisher publisher = createPublisher(props);

        OutboxEvent event = newEvent(BASE_TIME);
        when(repository.findPendingForUpdateSkipLocked(50)).thenReturn(List.of(event));
        doThrow(new InterruptedException("shutdown"))
                .when(sender)
                .send(eq(event), eq(props.sendTimeout()));

        try {
            publisher.pollAndPublish();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(event.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
            assertThat(event.getRetryCount()).isEqualTo(1);
        } finally {
            Thread.interrupted(); // clear flag for subsequent tests
        }
    }

    @Test
    @DisplayName("pollAndPublish does nothing when disabled")
    void skipsPollingWhenDisabled() {
        OutboxProperties props = propertiesWith(false, 50, 10, 5);
        OutboxPollingPublisher publisher = createPublisher(props);

        publisher.pollAndPublish();

        verify(repository, never()).findPendingForUpdateSkipLocked(any(Integer.class));
    }

    private OutboxPollingPublisher createPublisher(OutboxProperties props) {
        return new OutboxPollingPublisher(
                repository,
                sender,
                transactionTemplate,
                props,
                Optional.of(meterRegistry),
                Optional.of(clock));
    }

    private static OutboxProperties propertiesWith(
            boolean enabled, int batchSize, int maxBatchesPerTick, int maxRetries) {
        return new OutboxProperties(
                enabled,
                100L,
                batchSize,
                maxBatchesPerTick,
                maxRetries,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                Duration.ofSeconds(10),
                3000,
                3000,
                5000);
    }

    private static OutboxEvent newEvent(Instant createdAt) {
        return new OutboxEvent(
                UUID.randomUUID(),
                "ORDER",
                UUID.randomUUID().toString(),
                "PLACE_ORDER",
                KafkaTopicConstants.ORDER_COMMANDS,
                "BTC_USDT",
                "{\"commandType\":\"PLACE_ORDER\"}",
                createdAt,
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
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
