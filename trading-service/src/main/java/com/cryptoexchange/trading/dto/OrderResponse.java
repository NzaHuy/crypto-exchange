package com.cryptoexchange.trading.dto;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Public REST response representing a spot trading order, formatting all decimal amounts as strings
 * to preserve full precision across JSON clients.
 */
public record OrderResponse(
        UUID id,
        String clientOrderId,
        String symbol,
        OrderSide side,
        OrderType type,
        TimeInForce timeInForce,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal filledQuantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal filledQuoteQuantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal avgPrice,
        OrderStatus status,
        Instant createdAt) {

    /** Maps a persisted {@link OrderEntity} to its public API representation. */
    public static OrderResponse from(OrderEntity order) {
        return new OrderResponse(
                order.getId(),
                order.getClientOrderId(),
                order.getSymbol(),
                order.getSide(),
                order.getType(),
                order.getTimeInForce(),
                order.getPrice(),
                order.getStopPrice(),
                order.getQuantity(),
                order.getFilledQuantity(),
                order.getFilledQuoteQuantity(),
                order.getAvgPrice(),
                order.getStatus(),
                order.getCreatedAt());
    }
}
