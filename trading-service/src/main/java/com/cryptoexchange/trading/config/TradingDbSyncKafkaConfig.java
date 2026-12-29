package com.cryptoexchange.trading.config;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.trading.service.TradingDbProjection;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Kafka configuration for the trading database projection consumer with tiered dead-letter routing.
 *
 * <p>Routes deserialization and business errors immediately to {@code <topic>.DLT} (0 retries) and
 * retries all other failures 3 times with a 1-second fixed backoff before dead-lettering, keeping
 * raw payloads out of logs and recording {@code kafka.dlt.published} metrics.
 */
@Configuration
public class TradingDbSyncKafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(TradingDbSyncKafkaConfig.class);

    static final String DLT_PUBLISHED_METRIC = "kafka.dlt.published";
    static final long RETRY_BACKOFF_MS = 1_000L;
    static final long MAX_RETRIES = 3L;
    private static final Duration DLT_SEND_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, byte[]>
            tradingDbSyncKafkaListenerContainerFactory(
                    KafkaProperties properties,
                    ObjectProvider<SslBundles> sslBundles,
                    KafkaTemplate<String, Object> kafkaTemplate,
                    ObjectProvider<MeterRegistry> meterRegistryProvider,
                    @Value("${trading.kafka.db-sync.concurrency:6}") int concurrency) {
        Map<String, Object> consumerProperties =
                new HashMap<>(properties.buildConsumerProperties(sslBundles.getIfAvailable()));
        consumerProperties.put(
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        consumerProperties.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);

        DefaultErrorHandler errorHandler =
                createDltErrorHandler(
                        kafkaTemplate,
                        meterRegistryProvider.getIfAvailable(),
                        TradingDbProjection.CONSUMER_GROUP);

        ConcurrentKafkaListenerContainerFactory<String, byte[]> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(consumerProperties));
        factory.setConcurrency(concurrency);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.getContainerProperties().setObservationEnabled(true);
        factory.setCommonErrorHandler(errorHandler);
        return factory;
    }

    static DefaultErrorHandler createDltErrorHandler(
            KafkaTemplate<String, Object> kafkaTemplate,
            MeterRegistry meterRegistry,
            String consumerGroup) {
        DeadLetterPublishingRecoverer publishingRecoverer =
                new DeadLetterPublishingRecoverer(
                        kafkaTemplate,
                        (record, ex) ->
                                new TopicPartition(
                                        KafkaTopicConstants.dltTopic(record.topic()),
                                        record.partition()));
        publishingRecoverer.setFailIfSendResultIsError(true);
        publishingRecoverer.setWaitForSendResultTimeout(DLT_SEND_TIMEOUT);

        ConsumerRecordRecoverer observingRecoverer =
                (ConsumerRecord<?, ?> record, Exception exception) -> {
                    publishingRecoverer.accept(record, exception);
                    Throwable root = unwrapListenerException(exception);
                    String exceptionName = root.getClass().getSimpleName();
                    log.error(
                            "Routed record to DLT: topic={}, dltTopic={}, partition={}, offset={},"
                                    + " consumerGroup={}, exception={}",
                            record.topic(),
                            KafkaTopicConstants.dltTopic(record.topic()),
                            record.partition(),
                            record.offset(),
                            consumerGroup,
                            exceptionName);
                    if (meterRegistry != null) {
                        Counter.builder(DLT_PUBLISHED_METRIC)
                                .tag("topic", record.topic())
                                .tag("consumer_group", consumerGroup)
                                .tag("exception", exceptionName)
                                .register(meterRegistry)
                                .increment();
                    }
                };

        DefaultErrorHandler errorHandler =
                new DefaultErrorHandler(
                        observingRecoverer, new FixedBackOff(RETRY_BACKOFF_MS, MAX_RETRIES));
        errorHandler.addNotRetryableExceptions(
                DeserializationException.class,
                JsonProcessingException.class,
                MessageConversionException.class,
                BusinessException.class,
                IllegalArgumentException.class);
        errorHandler.setCommitRecovered(true);
        return errorHandler;
    }

    private static Throwable unwrapListenerException(Exception exception) {
        if (exception instanceof ListenerExecutionFailedException && exception.getCause() != null) {
            return exception.getCause();
        }
        return exception;
    }
}
