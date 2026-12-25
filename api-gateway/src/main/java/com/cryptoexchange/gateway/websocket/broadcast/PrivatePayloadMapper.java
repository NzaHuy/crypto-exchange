package com.cryptoexchange.gateway.websocket.broadcast;

import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.event.BalanceUpdatedEvent;
import com.cryptoexchange.common.event.OrderAcceptedEvent;
import com.cryptoexchange.common.event.OrderCancelledEvent;
import com.cryptoexchange.common.event.OrderExpiredEvent;
import com.cryptoexchange.common.event.OrderRejectedEvent;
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
        return new PrivateOrderPayload(
                ORDER_ACCEPTED,
                event.eventId().toString(),
                event.orderId().toString(),
                event.clientOrderId(),
                event.symbol().value(),
                event.side().name(),
                event.type().name(),
                event.timeInForce().name(),
                event.status().name(),
                toPlain(event.price()),
                toPlain(event.stopPrice()),
                toPlain(event.quantity()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(OrderTriggeredEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return new PrivateOrderPayload(
                ORDER_TRIGGERED,
                event.eventId().toString(),
                event.orderId().toString(),
                event.clientOrderId(),
                event.symbol().value(),
                event.side().name(),
                OrderType.STOP_LIMIT.name(),
                event.timeInForce().name(),
                event.status().name(),
                toPlain(event.price()),
                toPlain(event.stopPrice()),
                toPlain(event.quantity()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(
            TradeExecutedEvent event, TradeParticipant participant, boolean isMaker) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(participant, "participant must not be null");
        return new PrivateOrderPayload(
                ORDER_TRADE,
                event.eventId().toString(),
                participant.orderId().toString(),
                null,
                event.symbol().value(),
                participant.side().name(),
                null,
                null,
                participant.status().name(),
                null,
                null,
                null,
                null,
                null,
                toPlain(participant.cumulativeFilledQuantity()),
                event.tradeId().toString(),
                event.tradeSequence(),
                toPlain(event.price()),
                toPlain(event.quantity()),
                toPlain(participant.orderPrice()),
                toPlain(participant.fee()),
                participant.feeAsset().code(),
                isMaker,
                null,
                null,
                null,
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(OrderCancelledEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return new PrivateOrderPayload(
                ORDER_CANCELLED,
                event.eventId().toString(),
                event.orderId().toString(),
                null,
                event.symbol().value(),
                event.side().name(),
                null,
                null,
                OrderStatus.CANCELLED.name(),
                toPlain(event.price()),
                null,
                null,
                toPlain(event.remainingQuantity()),
                toPlain(event.filledQuantity()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                event.reason().name(),
                null,
                null,
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(OrderExpiredEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return new PrivateOrderPayload(
                ORDER_EXPIRED,
                event.eventId().toString(),
                event.orderId().toString(),
                null,
                event.symbol().value(),
                event.side().name(),
                null,
                null,
                OrderStatus.EXPIRED.name(),
                toPlain(event.price()),
                null,
                null,
                toPlain(event.remainingQuantity()),
                toPlain(event.filledQuantity()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                event.timestamp().toEpochMilli());
    }

    public static PrivateOrderPayload toOrderPayload(OrderRejectedEvent event) {
        Objects.requireNonNull(event, "event must not be null");
        return new PrivateOrderPayload(
                ORDER_REJECTED,
                event.eventId().toString(),
                event.orderId().toString(),
                null,
                event.symbol().value(),
                event.side().name(),
                null,
                null,
                OrderStatus.REJECTED.name(),
                toPlain(event.price()),
                null,
                null,
                toPlain(event.remainingQuantity()),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                event.reasonCode().name(),
                event.reasonMessage(),
                event.timestamp().toEpochMilli());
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

    private static String toPlain(BigDecimal value) {
        return value != null ? value.toPlainString() : null;
    }
}
