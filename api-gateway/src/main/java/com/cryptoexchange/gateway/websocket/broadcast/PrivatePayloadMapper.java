package com.cryptoexchange.gateway.websocket.broadcast;

import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
import com.cryptoexchange.common.event.OrderTerminationEvent;
import com.cryptoexchange.common.event.OrderTriggeredEvent;
import com.cryptoexchange.common.event.TradeExecutedEvent;
import com.cryptoexchange.common.event.TradeParticipant;
import com.cryptoexchange.gateway.websocket.model.PrivateBalancePayload;
import com.cryptoexchange.gateway.websocket.model.PrivateOrderPayload;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Pure mapping functions transforming internal domain events into readable camelCase private stream
 * payloads for {@code account@order} and {@code account@balance}.
 */
public final class PrivatePayloadMapper {

    public static final String ACCOUNT_ORDER_STREAM = "account@order";
    public static final String ACCOUNT_BALANCE_STREAM = "account@balance";

    private static final String ORDER_ACCEPTED = "ORDER_ACCEPTED";
    private static final String ORDER_TRIGGERED = "ORDER_TRIGGERED";
    private static final String ORDER_TRADE = "ORDER_TRADE";
    private static final String ORDER_CANCELLED = "ORDER_CANCELLED";
    private static final String ORDER_EXPIRED = "ORDER_EXPIRED";
    private static final String ORDER_REJECTED = "ORDER_REJECTED";
    private static final String BALANCE_UPDATED = "BALANCE_UPDATED";

    private PrivatePayloadMapper() {}

    public static PrivateOrderPayload toOrderPayload(OrderAcceptedEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return toLifecyclePayload(
                ORDER_ACCEPTED,
                event.eventId().toString(),
                event.orderId().toString(),
                event.clientOrderId(),
                event.symbol().value(),
                event.side().name(),
                event.type(),
                event.timeInForce().name(),
                event.status(),
                event.price(),
                event.stopPrice(),
                event.quantity(),
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(OrderTriggeredEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return toLifecyclePayload(
                ORDER_TRIGGERED,
                event.eventId().toString(),
                event.orderId().toString(),
                event.clientOrderId(),
                event.symbol().value(),
                event.side().name(),
                OrderType.STOP_LIMIT,
                event.timeInForce().name(),
                event.status(),
                event.price(),
                event.stopPrice(),
                event.quantity(),
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(
            TradeExecutedEvent event, TradeParticipant participant, boolean isMaker) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(participant, "participant must not be null");
        return new PrivateOrderPayload.Trade(
                ORDER_TRADE,
                event.eventId().toString(),
                participant.orderId().toString(),
                event.symbol().value(),
                participant.side().name(),
                participant.status().name(),
                event.tradeId().toString(),
                event.tradeSequence(),
                toPlain(event.price()),
                toPlain(event.quantity()),
                toPlain(participant.orderPrice()),
                toPlain(participant.cumulativeFilledQuantity()),
                toPlain(participant.fee()),
                participant.feeAsset().code(),
                isMaker,
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(OrderCancelledEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return toTerminationPayload(
                ORDER_CANCELLED,
                event,
                OrderStatus.CANCELLED,
                event.filledQuantity(),
                event.reason().name(),
                null,
                null);
    }

    public static PrivateOrderPayload toOrderPayload(OrderExpiredEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return toTerminationPayload(
                ORDER_EXPIRED,
                event,
                OrderStatus.EXPIRED,
                event.filledQuantity(),
                null,
                null,
                null);
    }

    public static PrivateOrderPayload toOrderPayload(OrderRejectedEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return toTerminationPayload(
                ORDER_REJECTED,
                event,
                OrderStatus.REJECTED,
                null,
                null,
                event.reasonCode().name(),
                event.reasonMessage());
    }

    public static PrivateBalancePayload toBalancePayload(BalanceUpdatedEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        List<PrivateBalancePayload.AssetBalance> balances =
                event.balances().stream()
                        .map(
                                snapshot ->
                                        new PrivateBalancePayload.AssetBalance(
                                                snapshot.asset().code(),
                                                snapshot.available().toPlainString(),
                                                snapshot.locked().toPlainString(),
                                                snapshot.total().toPlainString()))
                        .toList();
        return new PrivateBalancePayload(
                BALANCE_UPDATED,
                event.eventId().toString(),
                event.reason().name(),
                event.referenceId(),
                balances,
                event.timestamp().toEpochMilli());
    }

    private static PrivateOrderPayload.Lifecycle toLifecyclePayload(
            String eventType,
            String eventId,
            String orderId,
            String clientOrderId,
            String symbol,
            String side,
            OrderType orderType,
            String timeInForce,
            OrderStatus status,
            BigDecimal price,
            BigDecimal stopPrice,
            BigDecimal quantity,
            long timestamp) {
        return new PrivateOrderPayload.Lifecycle(
                eventType,
                eventId,
                orderId,
                clientOrderId,
                symbol,
                side,
                orderType.name(),
                timeInForce,
                status.name(),
                toPlain(price),
                toPlain(stopPrice),
                toPlain(quantity),
                timestamp);
    }

    private static PrivateOrderPayload.Termination toTerminationPayload(
            String eventType,
            OrderTerminationEvent event,
            OrderStatus status,
            BigDecimal filledQuantity,
            String reason,
            String reasonCode,
            String reasonMessage) {
        return new PrivateOrderPayload.Termination(
                eventType,
                event.eventId().toString(),
                event.orderId().toString(),
                event.symbol().value(),
                event.side().name(),
                status.name(),
                toPlain(event.price()),
                toPlain(event.remainingQuantity()),
                toPlain(filledQuantity),
                reason,
                reasonCode,
                reasonMessage,
                event.timestamp().toEpochMilli());
    }

    private static String toPlain(BigDecimal value) {
        return value != null ? value.toPlainString() : null;
    }
}
