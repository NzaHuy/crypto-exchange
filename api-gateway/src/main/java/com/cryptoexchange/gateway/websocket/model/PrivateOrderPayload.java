package com.cryptoexchange.gateway.websocket.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Readable camelCase wire payload pushed to authenticated clients on {@code account@order}.
 *
 * <p>Omits {@code userId} because the WebSocket session is already bound to a single authenticated
 * user, and omits null fields that do not apply to the specific {@code eventType}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PrivateOrderPayload(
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
        String remainingQuantity,
        String filledQuantity,
        String cumulativeFilledQuantity,
        String tradeId,
        Long tradeSequence,
        String executionPrice,
        String executionQuantity,
        String orderPrice,
        String fee,
        String feeAsset,
        Boolean isMaker,
        String reason,
        String reasonCode,
        String reasonMessage,
        long timestamp) {}
