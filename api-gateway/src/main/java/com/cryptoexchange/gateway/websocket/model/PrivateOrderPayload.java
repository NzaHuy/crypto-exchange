package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Readable camelCase wire payload variants pushed to authenticated clients on {@code
 * account@order}.
 *
 * <p>Uses a sealed hierarchy so each event category carries only its relevant fields without long
 * positional null padding. Every variant omits {@code userId} because the WebSocket session is
 * already bound to a single authenticated user.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public sealed interface PrivateOrderPayload
        permits PrivateOrderPayload.Lifecycle,
                PrivateOrderPayload.Trade,
                PrivateOrderPayload.Termination {

    String eventType();

    String eventId();

    String orderId();

    String symbol();

    String side();

    String status();

    long timestamp();

    /** Wire payload for {@code ORDER_ACCEPTED} and {@code ORDER_TRIGGERED} events. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Lifecycle(
            String eventType,
            String eventId,
            String orderId,
            String clientOrderId,
            String symbol,
            String side,
            String type,
            String timeInForce,
            String status,
            String price,
            String stopPrice,
            String quantity,
            long timestamp)
            implements PrivateOrderPayload {}

    /** Wire payload for {@code ORDER_TRADE} events projected separately for maker and taker. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Trade(
            String eventType,
            String eventId,
            String orderId,
            String symbol,
            String side,
            String status,
            String tradeId,
            long tradeSequence,
            String executionPrice,
            String executionQuantity,
            String orderPrice,
            String cumulativeFilledQuantity,
            String fee,
            String feeAsset,
            boolean isMaker,
            long timestamp)
            implements PrivateOrderPayload {}

    /**
     * Wire payload for {@code ORDER_CANCELLED}, {@code ORDER_EXPIRED}, and {@code ORDER_REJECTED}
     * events.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Termination(
            String eventType,
            String eventId,
            String orderId,
            String symbol,
            String side,
            String status,
            String price,
            String remainingQuantity,
            String filledQuantity,
            String reason,
            String reasonCode,
            String reasonMessage,
            long timestamp)
            implements PrivateOrderPayload {}
}
