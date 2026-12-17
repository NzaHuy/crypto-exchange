package com.cryptoexchange.trading.dto;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Order details and recorded execution totals exposed by order queries. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record OrderReadResponse(
        UUID id,
        String clientOrderId,
        String symbol,
        OrderSide side,
        OrderType type,
        TimeInForce timeInForce,
        String price,
        String stopPrice,
        String quantity,
        String filledQuantity,
        String filledQuoteQuantity,
        String avgPrice,
        String totalFee,
        String feeAsset,
        OrderStatus status,
        Instant createdAt) {

    public static OrderReadResponse from(OrderEntity order) {
        return new OrderReadResponse(
                order.getId(),
                order.getClientOrderId(),
                order.getSymbol(),
                order.getSide(),
                order.getType(),
                order.getTimeInForce(),
                plainAmount(order.getPrice()),
                plainAmount(order.getStopPrice()),
                order.getQuantity().toPlainString(),
                order.getFilledQuantity().toPlainString(),
                order.getFilledQuoteQuantity().toPlainString(),
                order.getFilledQuantity().signum() > 0 ? order.getAvgPrice().toPlainString() : null,
                order.getTotalFee().toPlainString(),
                order.getFeeAsset(),
                order.getStatus(),
                order.getCreatedAt());
    }

    private static String plainAmount(BigDecimal amount) {
        return amount == null ? null : amount.toPlainString();
    }
}
