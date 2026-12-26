package com.cryptoexchange.common.command;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.event.OrderSpecification;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Command to place a new order on the matching engine.
 *
 * @param commandId unique identifier of this command for deduplication
 * @param timestamp creation timestamp of the command
 * @param traceId distributed tracing identifier
 * @param orderId unique ID assigned to the new order
 * @param userId ID of the user placing the order
 * @param clientOrderId optional client-assigned idempotent tracking ID
 * @param symbol trading pair symbol (e.g. BTC_USDT)
 * @param side BUY or SELL
 * @param type LIMIT, MARKET, or STOP_LIMIT
 * @param price limit price; null for pure MARKET orders
 * @param quantity total order quantity
 * @param timeInForce GTC, IOC, or FOK
 * @param stopPrice activation trigger price for STOP_LIMIT orders; null otherwise
 * @param executionPriceBound optional reference-price bound for MARKET orders (max price for BUY,
 *     min price for SELL); null otherwise
 */
public record PlaceOrderCommand(
        @NotNull UUID commandId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        String clientOrderId,
        @NotNull @Valid Symbol symbol,
        @NotNull OrderSide side,
        @NotNull OrderType type,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        TimeInForce timeInForce,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal executionPriceBound)
        implements OrderCommand, OrderSpecification {

    /** Compact constructor enforcing domain invariants for order placement. */
    public PlaceOrderCommand {
        Objects.requireNonNull(commandId, "commandId must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
        timeInForce = type.validatePlacement(price, stopPrice, timeInForce);
        if (executionPriceBound != null && type != OrderType.MARKET) {
            throw new IllegalArgumentException(
                    "executionPriceBound is only allowed for MARKET orders");
        }
    }

    /** Convenience constructor without executionPriceBound. */
    public PlaceOrderCommand(
            UUID commandId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String clientOrderId,
            Symbol symbol,
            OrderSide side,
            OrderType type,
            BigDecimal price,
            BigDecimal quantity,
            TimeInForce timeInForce,
            BigDecimal stopPrice) {
        this(
                commandId,
                timestamp,
                traceId,
                orderId,
                userId,
                clientOrderId,
                symbol,
                side,
                type,
                price,
                quantity,
                timeInForce,
                stopPrice,
                null);
    }

    /** Convenience constructor accepting symbol as String without executionPriceBound. */
    public PlaceOrderCommand(
            UUID commandId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String clientOrderId,
            String symbol,
            OrderSide side,
            OrderType type,
            BigDecimal price,
            BigDecimal quantity,
            TimeInForce timeInForce,
            BigDecimal stopPrice) {
        this(
                commandId,
                timestamp,
                traceId,
                orderId,
                userId,
                clientOrderId,
                Symbol.of(symbol),
                side,
                type,
                price,
                quantity,
                timeInForce,
                stopPrice,
                null);
    }
}
