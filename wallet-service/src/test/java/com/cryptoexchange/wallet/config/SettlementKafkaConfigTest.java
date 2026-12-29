package com.cryptoexchange.wallet.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.wallet.service.SettlementService;
import com.fasterxml.jackson.core.JsonParseException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import org.springframework.kafka.support.serializer.DelegatingByTopicSerializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.messaging.converter.MessageConversionException;

class SettlementKafkaConfigTest {

    @SuppressWarnings("unchecked")
    @Test
    void routesNonRetryableExceptionsImmediatelyToDltPreservingBytesAndPartition() {
        KafkaTemplate<String, byte[]> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.completedFuture(
                                sendResult(KafkaTopicConstants.TRADES, 3)));
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler =
                SettlementKafkaConfig.createDltErrorHandler(
                        kafkaTemplate, meterRegistry, SettlementService.CONSUMER_GROUP);

        List<Exception> nonRetryable =
                List.of(
                        new JsonParseException(null, "bad json"),
                        new IllegalArgumentException("null event"),
                        new BusinessException(ErrorCode.INVALID_INPUT, "invalid"),
                        new DeserializationException(
                                "bad bytes", new byte[] {(byte) 0xff, (byte) 0xfe}, false, null),
                        new MessageConversionException("conversion failed"));

        byte[] rawPayload = new byte[] {(byte) 0xff, (byte) 0xfe, 0x01};
        for (int i = 0; i < nonRetryable.size(); i++) {
            ConsumerRecord<String, byte[]> record =
                    new ConsumerRecord<>(KafkaTopicConstants.TRADES, 3, i, "BTC_USDT", rawPayload);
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

        ArgumentCaptor<ProducerRecord<String, byte[]>> sent =
                ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate, times(nonRetryable.size())).send(sent.capture());
        assertThat(sent.getAllValues())
                .allSatisfy(
                        pr -> {
                            assertThat(pr.topic())
                                    .isEqualTo(
                                            KafkaTopicConstants.dltTopic(
                                                    KafkaTopicConstants.TRADES));
                            assertThat(pr.partition()).isEqualTo(3);
                            assertThat(pr.value()).isEqualTo(rawPayload);
                        });

        Counter counter =
                meterRegistry
                        .find(SettlementKafkaConfig.DLT_PUBLISHED_METRIC)
                        .tags(
                                "topic", KafkaTopicConstants.TRADES,
                                "consumer_group", SettlementService.CONSUMER_GROUP,
                                "exception", "BusinessException")
                        .counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(1.0);
    }

    @SuppressWarnings("unchecked")
    @Test
    void doesNotIncrementMetricWhenDltPublishFails() {
        KafkaTemplate<String, byte[]> kafkaTemplate = mock(KafkaTemplate.class);
        CompletableFuture<SendResult<String, byte[]>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker down"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failed);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler =
                SettlementKafkaConfig.createDltErrorHandler(
                        kafkaTemplate, meterRegistry, SettlementService.CONSUMER_GROUP);

        ConsumerRecord<String, byte[]> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.TRADES,
                        0,
                        0L,
                        "BTC_USDT",
                        "bad".getBytes(StandardCharsets.UTF_8));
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
        assertThat(meterRegistry.find(SettlementKafkaConfig.DLT_PUBLISHED_METRIC).counters())
                .isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void retriesIllegalStateExceptionThreeTimesBeforeDlt() {
        KafkaTemplate<String, byte[]> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(
                        CompletableFuture.completedFuture(
                                sendResult(KafkaTopicConstants.TRADES, 1)));
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        DefaultErrorHandler errorHandler =
                SettlementKafkaConfig.createDltErrorHandler(
                        kafkaTemplate, meterRegistry, SettlementService.CONSUMER_GROUP);

        ConsumerRecord<String, byte[]> record =
                new ConsumerRecord<>(
                        KafkaTopicConstants.TRADES,
                        1,
                        5L,
                        "BTC_USDT",
                        "{}".getBytes(StandardCharsets.UTF_8));
        Exception ex =
                new ListenerExecutionFailedException(
                        "missing account", new IllegalStateException("Missing settlement account"));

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
                        .find(SettlementKafkaConfig.DLT_PUBLISHED_METRIC)
                        .tags(
                                "topic", KafkaTopicConstants.TRADES,
                                "consumer_group", SettlementService.CONSUMER_GROUP,
                                "exception", "IllegalStateException")
                        .counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(1.0);
    }

    @Test
    void delegatingSerializerSupportsStringBalanceEventsAndRawByteDlts() {
        try (DelegatingByTopicSerializer serializer = new DelegatingByTopicSerializer()) {
            serializer.configure(
                    Map.of(
                            "spring.kafka.value.serialization.bytopic.default",
                            StringSerializer.class.getName(),
                            "spring.kafka.value.serialization.bytopic.config",
                            "trading[.](order-events|trades)[.]DLT:"
                                    + ByteArraySerializer.class.getName()),
                    false);
            byte[] raw = new byte[] {(byte) 0xff, (byte) 0xfe, 0x01};
            assertThat(
                            serializer.serialize(
                                    KafkaTopicConstants.dltTopic(KafkaTopicConstants.TRADES),
                                    new RecordHeaders(),
                                    raw))
                    .isEqualTo(raw);
            assertThat(
                            serializer.serialize(
                                    KafkaTopicConstants.dltTopic(KafkaTopicConstants.ORDER_EVENTS),
                                    new RecordHeaders(),
                                    raw))
                    .isEqualTo(raw);
            assertThat(
                            serializer.serialize(
                                    KafkaTopicConstants.BALANCE_EVENTS,
                                    new RecordHeaders(),
                                    "{\"ok\":true}"))
                    .isEqualTo("{\"ok\":true}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static SendResult<String, byte[]> sendResult(String topic, int partition) {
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
