package com.cryptoexchange.trading.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.trading.service.TradingDbProjection;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

class TradingDbSyncConsumerTest {

    private final ObjectMapper mapper =
            JsonMapper.builder().addModule(new JavaTimeModule()).build();
    private final TradingDbProjection projection = mock(TradingDbProjection.class);
    private final TradingDbSyncConsumer consumer = new TradingDbSyncConsumer(mapper, projection);

    @Test
    void decodesOrderEventOnItsTopic() throws Exception {
        OrderCancelledEvent event = cancelledEvent();

        consumer.onMessage(
                record(KafkaTopicConstants.ORDER_EVENTS, mapper.writeValueAsBytes(event)));

        verify(projection).apply(event);
    }

    @Test
    void rejectsOrderEventOnTradesTopic() throws Exception {
        byte[] payload = mapper.writeValueAsBytes(cancelledEvent());

        assertThatThrownBy(() -> consumer.onMessage(record(KafkaTopicConstants.TRADES, payload)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(projection);
    }

    @Test
    void rejectsMalformedJsonBeforeProjection() {
        byte[] payload = "{invalid".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(
                        () -> consumer.onMessage(record(KafkaTopicConstants.ORDER_EVENTS, payload)))
                .isInstanceOf(JsonProcessingException.class);
        verifyNoInteractions(projection);
    }

    private static ConsumerRecord<String, byte[]> record(String topic, byte[] payload) {
        return new ConsumerRecord<>(topic, 0, 0, "BTC_USDT", payload);
    }

    private static OrderCancelledEvent cancelledEvent() {
        return new OrderCancelledEvent(
                UUID.randomUUID(),
                Instant.EPOCH,
                null,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "BTC_USDT",
                OrderSide.SELL,
                new BigDecimal("120"),
                BigDecimal.ONE,
                null,
                CancellationReason.USER_REQUESTED);
    }
}
