package com.cryptoexchange.trading.snapshot;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.model.Symbol;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable DTO representing a resting or conditional stop order within a matching engine snapshot.
 */
public record RestingOrderDto(
        long orderId,
        UUID externalOrderId,
        UUID userId,
        Symbol symbol,
        OrderSide side,
        OrderType type,
        TimeInForce timeInForce,
        long price,
        long stopPrice,
        long initialQuantity,
        long remainingQuantity,
        OrderStatus status,
        long timestamp) {

    public RestingOrderDto {
        Objects.requireNonNull(externalOrderId, "externalOrderId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(timeInForce, "timeInForce must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
