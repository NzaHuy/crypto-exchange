package com.cryptoexchange.trading.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.fasterxml.jackson.core.JsonParseException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.messaging.converter.MessageConversionException;

class TradingDbSyncKafkaConfigTest {

    @SuppressWarnings("unchecked")
    @Test
    void routesNonRetryableExceptionsImmediatelyToDltAndIncrementsMetric() {
        KafkaTemplate<String, Object> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.completedFuture(
                                sendResult(KafkaTopicConstants.TRADES, 2)));
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler =
                TradingDbSyncKafkaConfig.createDltErrorHandler(
                        kafkaTemplate, meterRegistry, "trading-db-sync");

        List<Exception> nonRetryable =
                List.of(
                        new JsonParseException(null, "bad json"),
                        new IllegalArgumentException("unexpected event"),
                        new BusinessException(ErrorCode.INVALID_INPUT, "bad domain"),
                        new DeserializationException(
                                "bad bytes", "x".getBytes(StandardCharsets.UTF_8), false, null),
                        new MessageConversionException("conversion failed"));

        for (int i = 0; i < nonRetryable.size(); i++) {
            ConsumerRecord<String, byte[]> record =
                    new ConsumerRecord<>(
                            KafkaTopicConstants.TRADES,
                            2,
                            i,
                            "BTC_USDT",
                            "raw".getBytes(StandardCharsets.UTF_8));
            Exception wrapped =
                    new ListenerExecutionFailedException("listener failed", nonRetryable.get(i));
            boolean handled =
                    errorHandler.handleOne(
                            wrapped,
                            record,
                            mock(Consumer.class),
                            mock(MessageListenerContainer.class));
            assertThat(handled).isTrue();
        }

        ArgumentCaptor<ProducerRecord<String, Object>> sent =
                ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, times(nonRetryable.size())).send(sent.capture());
        assertThat(sent.getAllValues())
                .allSatisfy(
                        pr -> {
                            assertThat(pr.topic())
                                    .isEqualTo(
                                            KafkaTopicConstants.dltTopic(
                                                    KafkaTopicConstants.TRADES));
                            assertThat(pr.partition()).isEqualTo(2);
                            assertThat(pr.value())
                                    .isEqualTo("raw".getBytes(StandardCharsets.UTF_8));
                        });

        Counter jsonCounter =
                meterRegistry
                        .find(TradingDbSyncKafkaConfig.DLT_PUBLISHED_METRIC)
                        .tags(
                                "topic", KafkaTopicConstants.TRADES,
                                "consumer_group", "trading-db-sync",
                                "exception", "JsonParseException")
                        .counter();
        assertThat(jsonCounter).isNotNull();
        assertThat(jsonCounter.count()).isEqualTo(1.0);
    }

    @SuppressWarnings("unchecked")
    @Test
    void doesNotIncrementMetricWhenDltPublishFails() {
        KafkaTemplate<String, Object> kafkaTemplate = mock(KafkaTemplate.class);
        CompletableFuture<SendResult<String, Object>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker down"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failed);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler =
                TradingDbSyncKafkaConfig.createDltErrorHandler(
                        kafkaTemplate, meterRegistry, "trading-db-sync");

        ConsumerRecord<String, byte[]> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_EVENTS,
                        0,
                        1L,
                        "BTC_USDT",
                        "raw".getBytes(StandardCharsets.UTF_8));
        Exception wrapped =
                new ListenerExecutionFailedException(
                        "listener failed", new IllegalArgumentException("bad"));

        boolean handled =
                errorHandler.handleOne(
                        wrapped,
                        record,
                        mock(Consumer.class),
                        mock(MessageListenerContainer.class));
        assertThat(handled).isFalse();
        assertThat(meterRegistry.find(TradingDbSyncKafkaConfig.DLT_PUBLISHED_METRIC).counters())
                .isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void retriesTransientAndDataIntegrityErrorsThreeTimesBeforeDlt() {
        KafkaTemplate<String, Object> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.completedFuture(
                                sendResult(KafkaTopicConstants.ORDER_EVENTS, 1)));
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler =
                TradingDbSyncKafkaConfig.createDltErrorHandler(
                        kafkaTemplate, meterRegistry, "trading-db-sync");

        ConsumerRecord<String, byte[]> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.ORDER_EVENTS,
                        1,
                        10L,
                        "BTC_USDT",
                        "{}".getBytes(StandardCharsets.UTF_8));
        Exception ex =
                new ListenerExecutionFailedException(
                        "db conflict", new DataIntegrityViolationException("fk violation"));

        // Note: handleRemaining sleeps 1s per retry; verify first 3 attempts do NOT publish and 4th
        // does by using BackOff check via isRetryable? No, run handleOne directly (no sleep until
        // exhausted, wait handleOne does backOff.nextBackOff() which returns 1000L without sleeping
        // — DefaultErrorHandler sleeps inside handleOne). Use IllegalStateException? Wait: 3s is
        // fine for a single unit test.
        assertThat(
                        errorHandler.handleOne(
                                ex,
                                record,
                                mock(Consumer.class),
                                mock(MessageListenerContainer.class)))
                .isFalse();
        assertThat(
                        errorHandler.handleOne(
                                ex,
                                record,
                                mock(Consumer.class),
                                mock(MessageListenerContainer.class)))
                .isFalse();
        assertThat(
                        errorHandler.handleOne(
                                ex,
                                record,
                                mock(Consumer.class),
                                mock(MessageListenerContainer.class)))
                .isFalse();
        assertThat(
                        errorHandler.handleOne(
                                ex,
                                record,
                                mock(Consumer.class),
                                mock(MessageListenerContainer.class)))
                .isTrue();

        verify(kafkaTemplate, times(1)).send(any(ProducerRecord.class));
        Counter counter =
                meterRegistry
                        .find(TradingDbSyncKafkaConfig.DLT_PUBLISHED_METRIC)
                        .tags(
                                "topic", KafkaTopicConstants.ORDER_EVENTS,
                                "consumer_group", "trading-db-sync",
                                "exception", "DataIntegrityViolationException")
                        .counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(1.0);
    }

    private static SendResult<String, Object> sendResult(String topic, int partition) {
        RecordMetadata metadata =
                new RecordMetadata(
                        new TopicPartition(KafkaTopicConstants.dltTopic(topic), partition),
                        0L,
                        0,
                        0L,
                        0,
                        0);
        return new SendResult<>(
                new ProducerRecord<>(
                        KafkaTopicConstants.dltTopic(topic), partition, "k", new byte[0]),
                metadata);
    }
}
