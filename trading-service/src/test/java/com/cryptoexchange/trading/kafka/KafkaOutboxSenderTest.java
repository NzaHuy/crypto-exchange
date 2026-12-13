package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.trading.config.OutboxProperties;
import com.cryptoexchange.trading.domain.OutboxEvent;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;

class KafkaOutboxSenderTest {

    @Test
    @DisplayName("buildProducerConfigs enforces idempotence, StringSerializer, and tight timeouts")
    void buildsIdempotentRawStringProducerConfigs() {
        KafkaProperties kafkaProperties = new KafkaProperties();
        OutboxProperties outboxProperties = OutboxProperties.defaults();

        Map<String, Object> configs =
                KafkaOutboxSender.buildProducerConfigs(kafkaProperties, outboxProperties);

        assertThat(configs)
                .containsEntry(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class)
                .containsEntry(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class)
                .containsEntry(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true)
                .containsEntry(ProducerConfig.ACKS_CONFIG, "all")
                .containsEntry(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5)
                .containsEntry(ProducerConfig.MAX_BLOCK_MS_CONFIG, 3000)
                .containsEntry(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 3000)
                .containsEntry(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 5000);
    }

    @Test
    @DisplayName("toProducerRecord attaches metadata headers and W3C traceparent when present")
    void buildsProducerRecordWithMetadataAndTraceparentHeaders() {
        UUID eventId = UUID.fromString("01930000-0000-7000-8000-000000000999");
        String aggregateId = "01930000-0000-7000-8000-000000000111";
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String payload = "{\"commandType\":\"PLACE_ORDER\",\"symbol\":\"BTC_USDT\"}";
        OutboxEvent event =
                new OutboxEvent(
                        eventId,
                        "ORDER",
                        aggregateId,
                        "PLACE_ORDER",
                        KafkaTopicConstants.ORDER_COMMANDS,
                        "BTC_USDT",
                        payload,
                        Instant.now(),
                        traceparent);

        ProducerRecord<String, String> record = KafkaOutboxSender.toProducerRecord(event);

        assertThat(record.topic()).isEqualTo(KafkaTopicConstants.ORDER_COMMANDS);
        assertThat(record.key()).isEqualTo("BTC_USDT");
        assertThat(record.value()).isEqualTo(payload);
        assertThat(headerValue(record, KafkaOutboxSender.HEADER_EVENT_ID))
                .isEqualTo(eventId.toString());
        assertThat(headerValue(record, KafkaOutboxSender.HEADER_EVENT_TYPE))
                .isEqualTo("PLACE_ORDER");
        assertThat(headerValue(record, KafkaOutboxSender.HEADER_AGGREGATE_ID))
                .isEqualTo(aggregateId);
        assertThat(headerValue(record, HeaderConstants.TRACEPARENT)).isEqualTo(traceparent);
    }

    @Test
    @DisplayName("toProducerRecord omits traceparent header when traceparent is null or blank")
    void omitsBlankTraceparentHeader() {
        OutboxEvent event =
                new OutboxEvent(
                        UUID.randomUUID(),
                        "ORDER",
                        UUID.randomUUID().toString(),
                        "PLACE_ORDER",
                        KafkaTopicConstants.ORDER_COMMANDS,
                        "ETH_USDT",
                        "{}",
                        Instant.now(),
                        "   ");

        ProducerRecord<String, String> record = KafkaOutboxSender.toProducerRecord(event);

        assertThat(record.headers().lastHeader(HeaderConstants.TRACEPARENT)).isNull();
    }

    @Test
    @DisplayName("destroy cleanly shuts down owned producer factory")
    void destroyDoesNotThrow() {
        KafkaOutboxSender sender =
                new KafkaOutboxSender(new KafkaProperties(), OutboxProperties.defaults());
        sender.destroy();
    }

    private static String headerValue(ProducerRecord<String, String> record, String key) {
        Header header = record.headers().lastHeader(key);
        assertThat(header).isNotNull();
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
