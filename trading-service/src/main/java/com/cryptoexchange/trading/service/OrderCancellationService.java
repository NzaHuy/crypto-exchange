package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.command.CancelOrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.ForbiddenException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import com.cryptoexchange.trading.security.TraceIdResolver;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.uuid.UuidCreator;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates user ownership and order cancellability, then records a transactional {@code
 * CANCEL_ORDER} outbox command for asynchronous processing by the matching engine.
 *
 * <p>Does not mutate {@code orders.status} directly so the matching engine remains the sole source
 * of truth for terminal state transitions when a fill races with cancellation.
 */
@Service
public class OrderCancellationService {

    private static final String AGGREGATE_TYPE_ORDER = "ORDER";
    private static final String EVENT_TYPE_CANCEL_ORDER = "CANCEL_ORDER";

    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    public OrderCancellationService(
            OrderRepository orderRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            Optional<Tracer> tracer) {
        this.orderRepository = orderRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper.copy();
        this.tracer = tracer.orElse(null);
    }

    /**
     * Verifies ownership and cancellable state ({@link OrderStatus#NEW} or {@link
     * OrderStatus#PARTIALLY_FILLED}) and writes a {@code CANCEL_ORDER} event to the transactional
     * outbox keyed by trading pair symbol.
     *
     * @param userId authenticated owner UUID
     * @param orderId target order UUID
     * @param traceId distributed tracing identifier
     * @return current order representation prior to asynchronous engine cancellation
     */
    @Transactional
    public OrderResponse cancelOrder(UUID userId, UUID orderId, String traceId) {
        OrderEntity order =
                orderRepository
                        .findById(orderId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                ErrorCode.ORDER_NOT_FOUND,
                                                "Order not found: " + orderId));
        if (!order.getUserId().equals(userId)) {
            throw new ForbiddenException("Order does not belong to the authenticated user");
        }
        validateCancellable(order);

        Instant now = Instant.now();
        UUID commandId = UuidCreator.getTimeOrderedEpoch();
        Symbol symbol = Symbol.of(order.getSymbol());
        CancelOrderCommand command =
                new CancelOrderCommand(commandId, now, traceId, order.getId(), userId, symbol);
        String payload = serializeCommand(command);

        OutboxEvent outboxEvent =
                new OutboxEvent(
                        commandId,
                        AGGREGATE_TYPE_ORDER,
                        order.getId().toString(),
                        EVENT_TYPE_CANCEL_ORDER,
                        KafkaTopicConstants.ORDER_COMMANDS,
                        symbol.value(),
                        payload,
                        now,
                        TraceIdResolver.resolveCurrentTraceparent(tracer));
        outboxEventRepository.save(outboxEvent);

        return OrderResponse.from(order);
    }

    private static void validateCancellable(OrderEntity order) {
        OrderStatus status = order.getStatus();
        if (status == OrderStatus.NEW || status == OrderStatus.PARTIALLY_FILLED) {
            return;
        }
        if (status.isTerminal()) {
            throw new BusinessException(
                    ErrorCode.ORDER_ALREADY_TERMINATED,
                    "Order " + order.getId() + " is already in terminal state: " + status);
        }
        throw new BusinessException(
                ErrorCode.INVALID_INPUT,
                "Order " + order.getId() + " cannot be cancelled in status: " + status);
    }

    private String serializeCommand(CancelOrderCommand command) {
        try {
            return objectMapper.writeValueAsString(command);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize CancelOrderCommand", ex);
        }
    }
}
