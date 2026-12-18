package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.command.CancelOrderCommand;
import com.cryptoexchange.common.command.OrderCommand;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.ForbiddenException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.domain.OutboxEvent;
import com.cryptoexchange.trading.domain.OutboxEventStatus;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.repository.OrderRepository;
import com.cryptoexchange.trading.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderCancellationServiceTest {

    private static final UUID USER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final UUID OTHER_USER_ID =
            UUID.fromString("01930000-0000-7000-8000-000000000999");
    private static final UUID ORDER_ID = UUID.fromString("01930000-0000-7000-8000-000000000202");

    @Mock private OrderRepository orderRepository;
    @Mock private OutboxEventRepository outboxEventRepository;

    private ObjectMapper objectMapper;
    private OrderCancellationService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        service =
                new OrderCancellationService(
                        orderRepository, outboxEventRepository, objectMapper, Optional.empty());
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"NEW", "PARTIALLY_FILLED"})
    @DisplayName("Writes CANCEL_ORDER outbox event for NEW or PARTIALLY_FILLED order owned by user")
    void shouldWriteCancelOrderOutboxEventForCancellableStatuses(OrderStatus status)
            throws Exception {
        OrderEntity order = sampleOrder(USER_ID, status);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        OrderResponse response = service.cancelOrder(USER_ID, ORDER_ID, "trace-cancel-1");

        assertThat(response.id()).isEqualTo(ORDER_ID);
        assertThat(response.symbol()).isEqualTo("BTC_USDT");
        assertThat(response.status()).isEqualTo(status);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());

        OutboxEvent saved = captor.getValue();
        assertThat(saved.getAggregateType()).isEqualTo("ORDER");
        assertThat(saved.getAggregateId()).isEqualTo(ORDER_ID.toString());
        assertThat(saved.getEventType()).isEqualTo("CANCEL_ORDER");
        assertThat(saved.getTopic()).isEqualTo(KafkaTopicConstants.ORDER_COMMANDS);
        assertThat(saved.getPartitionKey()).isEqualTo("BTC_USDT");
        assertThat(saved.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(saved.getTraceparent()).isNull();

        OrderCommand deserialized = objectMapper.readValue(saved.getPayload(), OrderCommand.class);
        assertThat(deserialized).isInstanceOf(CancelOrderCommand.class);
        CancelOrderCommand cancelCmd = (CancelOrderCommand) deserialized;
        assertThat(cancelCmd.commandId()).isEqualTo(saved.getId());
        assertThat(cancelCmd.orderId()).isEqualTo(ORDER_ID);
        assertThat(cancelCmd.userId()).isEqualTo(USER_ID);
        assertThat(cancelCmd.symbol()).isEqualTo(Symbol.of("BTC_USDT"));
        assertThat(cancelCmd.traceId()).isEqualTo("trace-cancel-1");
    }

    @Test
    @DisplayName("Propagates W3C traceparent from active Micrometer span into outbox event")
    void shouldPropagateTraceparentWhenSpanActive() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(context.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");
        when(context.spanId()).thenReturn("00f067aa0ba902b7");
        when(context.sampled()).thenReturn(true);
        when(span.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);

        OrderCancellationService tracedService =
                new OrderCancellationService(
                        orderRepository, outboxEventRepository, objectMapper, Optional.of(tracer));
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(sampleOrder(USER_ID, OrderStatus.NEW)));

        tracedService.cancelOrder(USER_ID, ORDER_ID, "trace-123");

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());
        assertThat(captor.getValue().getTraceparent())
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    }

    @Test
    @DisplayName("Throws ORDER_NOT_FOUND (404) when order does not exist")
    void shouldThrowNotFoundWhenOrderMissing() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancelOrder(USER_ID, ORDER_ID, "trace-404"))
                .isInstanceOf(ResourceNotFoundException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.ORDER_NOT_FOUND));

        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Throws FORBIDDEN (403) when order belongs to a different user")
    void shouldThrowForbiddenWhenUserDoesNotOwnOrder() {
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(sampleOrder(OTHER_USER_ID, OrderStatus.NEW)));

        assertThatThrownBy(() -> service.cancelOrder(USER_ID, ORDER_ID, "trace-403"))
                .isInstanceOf(ForbiddenException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.FORBIDDEN));

        verify(outboxEventRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"FILLED", "CANCELLED", "EXPIRED", "REJECTED"})
    @DisplayName("Throws ORDER_ALREADY_TERMINATED (400) for terminal order statuses")
    void shouldRejectTerminalStatuses(OrderStatus terminalStatus) {
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(sampleOrder(USER_ID, terminalStatus)));

        assertThatThrownBy(() -> service.cancelOrder(USER_ID, ORDER_ID, "trace-term"))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.ORDER_ALREADY_TERMINATED));

        verify(outboxEventRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderStatus.class,
            names = {"PENDING_NEW", "UNTRIGGERED", "TRIGGERED"})
    @DisplayName("Throws INVALID_INPUT (400) for non-cancellable non-terminal order statuses")
    void shouldRejectNonCancellableNonTerminalStatuses(OrderStatus nonCancellableStatus) {
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(sampleOrder(USER_ID, nonCancellableStatus)));

        assertThatThrownBy(() -> service.cancelOrder(USER_ID, ORDER_ID, "trace-non-cancel"))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));

        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Wraps serialization error in IllegalStateException without saving outbox event")
    void shouldThrowIllegalStateOnSerializationFailure() throws Exception {
        ObjectMapper failingCopy = mock(ObjectMapper.class);
        ObjectMapper sourceMapper = mock(ObjectMapper.class);
        when(sourceMapper.copy()).thenReturn(failingCopy);
        when(failingCopy.writeValueAsString(any()))
                .thenThrow(new JsonProcessingException("boom") {});

        OrderCancellationService failingService =
                new OrderCancellationService(
                        orderRepository, outboxEventRepository, sourceMapper, Optional.empty());
        when(orderRepository.findById(ORDER_ID))
                .thenReturn(Optional.of(sampleOrder(USER_ID, OrderStatus.NEW)));

        assertThatThrownBy(() -> failingService.cancelOrder(USER_ID, ORDER_ID, "trace-ser"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to serialize CancelOrderCommand");

        verify(outboxEventRepository, never()).save(any());
    }

    private static OrderEntity sampleOrder(UUID ownerId, OrderStatus status) {
        Instant now = Instant.parse("2026-12-10T00:00:00Z");
        return new OrderEntity(
                ORDER_ID,
                "cli-order-1",
                ownerId,
                "BTC_USDT",
                OrderSide.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                new BigDecimal("50000.00"),
                new BigDecimal("0.10000"),
                null,
                status,
                now,
                now);
    }
}
