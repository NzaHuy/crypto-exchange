package com.cryptoexchange.trading.kafka;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.trading.config.OutboxProperties;
import com.cryptoexchange.trading.domain.OutboxEvent;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Dedicated raw-JSON Kafka sender for transactional outbox events.
 *
 * <p>Owns its own idempotent {@link DefaultKafkaProducerFactory} configured with {@link
 * StringSerializer} so pre-serialized JSONB payloads are published without double-encoding and
 * without interfering with Spring Boot's default {@code KafkaTemplate<String, Object>}.
 */
@Component
public class KafkaOutboxSender implements OutboxKafkaSender {

    public static final String HEADER_EVENT_ID = "X-Event-Id";
    public static final String HEADER_EVENT_TYPE = "X-Event-Type";
    public static final String HEADER_AGGREGATE_ID = "X-Aggregate-Id";

    private static final int MAX_IN_FLIGHT_IDEMPOTENT = 5;

    private final DefaultKafkaProducerFactory<String, String> producerFactory;
    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaOutboxSender(KafkaProperties kafkaProperties, OutboxProperties outboxProperties) {
        Map<String, Object> props = buildProducerConfigs(kafkaProperties, outboxProperties);
        this.producerFactory = new DefaultKafkaProducerFactory<>(props);
        this.kafkaTemplate = new KafkaTemplate<>(this.producerFactory);
    }

    @Override
    public void send(OutboxEvent event, Duration timeout) throws Exception {
        ProducerRecord<String, String> record = toProducerRecord(event);
        kafkaTemplate.send(record).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void destroy() {
        if (producerFactory != null) {
            producerFactory.destroy();
        }
    }

    static Map<String, Object> buildProducerConfigs(
            KafkaProperties kafkaProperties, OutboxProperties outboxProperties) {
        Map<String, Object> props = new HashMap<>(kafkaProperties.buildProducerProperties(null));
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, MAX_IN_FLIGHT_IDEMPOTENT);
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, outboxProperties.producerMaxBlockMs());
        props.put(
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                outboxProperties.producerRequestTimeoutMs());
        props.put(
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
                outboxProperties.producerDeliveryTimeoutMs());
        return props;
    }

    static ProducerRecord<String, String> toProducerRecord(OutboxEvent event) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(event.getTopic(), event.getPartitionKey(), event.getPayload());
        addHeader(record, HEADER_EVENT_ID, event.getId().toString());
        addHeader(record, HEADER_EVENT_TYPE, event.getEventType());
        addHeader(record, HEADER_AGGREGATE_ID, event.getAggregateId());
        if (event.getTraceparent() != null && !event.getTraceparent().isBlank()) {
            addHeader(record, HeaderConstants.TRACEPARENT, event.getTraceparent());
        }
        return record;
    }

    private static void addHeader(ProducerRecord<String, String> record, String key, String value) {
        record.headers().add(key, value.getBytes(StandardCharsets.UTF_8));
    }
}
