package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.security.TraceIdResolver;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;

/** Builds transactional {@link OutboxEvent} rows for {@link OrderCommand} messages. */
final class OrderOutboxFactory {

    private static final String AGGREGATE_TYPE_ORDER = "ORDER";

    private OrderOutboxFactory() {}

    static OutboxEvent forCommand(
            OrderCommand command, String eventType, ObjectMapper objectMapper, Tracer tracer) {
        String payload = serialize(command, objectMapper);
        return new OutboxEvent(
                command.commandId(),
                AGGREGATE_TYPE_ORDER,
                command.orderId().toString(),
                eventType,
                KafkaTopicConstants.ORDER_COMMANDS,
                command.symbol().value(),
                payload,
                command.timestamp(),
                TraceIdResolver.resolveCurrentTraceparent(tracer));
    }

    private static String serialize(OrderCommand command, ObjectMapper objectMapper) {
        try {
            return objectMapper.writeValueAsString(command);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(
                    "Failed to serialize " + command.getClass().getSimpleName(), ex);
        }
    }
}
