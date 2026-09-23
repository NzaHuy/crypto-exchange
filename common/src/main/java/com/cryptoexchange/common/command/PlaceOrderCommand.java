package com.cryptoexchange.common.command;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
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
 */
public record PlaceOrderCommand(
        @NotNull UUID commandId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        String clientOrderId,
        @NotBlank String symbol,
        @NotNull OrderSide side,
        @NotNull OrderType type,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        TimeInForce timeInForce,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice)
        implements OrderCommand {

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
        if (type == OrderType.MARKET) {
            if (timeInForce != null && timeInForce != TimeInForce.IOC) {
                throw new IllegalArgumentException("MARKET orders only support IOC time-in-force");
            }
            timeInForce = TimeInForce.IOC;
            if (price != null) {
                throw new IllegalArgumentException("MARKET orders must not specify a price");
            }
            if (stopPrice != null) {
                throw new IllegalArgumentException("MARKET orders must not specify a stopPrice");
            }
        } else {
            if (timeInForce == null) {
                timeInForce = TimeInForce.GTC;
            }
            if (type == OrderType.LIMIT) {
                if (price == null) {
                    throw new IllegalArgumentException("LIMIT orders require a non-null price");
                }
                if (stopPrice != null) {
                    throw new IllegalArgumentException("LIMIT orders must not specify a stopPrice");
                }
            } else if (type == OrderType.STOP_LIMIT) {
                if (stopPrice == null) {
                    throw new IllegalArgumentException(
                            "STOP_LIMIT orders require a non-null stopPrice");
                }
                if (price == null) {
                    throw new IllegalArgumentException(
                            "STOP_LIMIT orders require a non-null limit price");
                }
            }
        }
    }
}
