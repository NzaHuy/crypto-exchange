package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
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
 * Event emitted when an order passes validation, balance reservation, and enters the order book.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the accepted order
 * @param userId ID of the user who owns the order
 * @param clientOrderId optional client-assigned tracking ID
 * @param symbol trading pair symbol (e.g. BTC_USDT)
 * @param side BUY or SELL
 * @param type LIMIT, MARKET, or STOP_LIMIT
 * @param price limit price; null for MARKET orders
 * @param quantity total order quantity
 * @param timeInForce GTC, IOC, or FOK
 * @param stopPrice activation trigger price for STOP_LIMIT orders; null otherwise
 * @param status order lifecycle status (typically NEW)
 */
public record OrderAcceptedEvent(
        @NotNull UUID eventId,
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
        @NotNull TimeInForce timeInForce,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @NotNull OrderStatus status)
        implements DomainEvent, OrderSpecification {

    /** Compact constructor enforcing event and order specification invariants. */
    public OrderAcceptedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(timeInForce, "timeInForce must not be null");
        Objects.requireNonNull(status, "status must not be null");

        if (quantity.signum() <= 0) {
            throw new IllegalArgumentException("quantity must be strictly positive");
        }
        if (price != null && price.signum() <= 0) {
            throw new IllegalArgumentException("price must be strictly positive when specified");
        }
        if (stopPrice != null && stopPrice.signum() <= 0) {
            throw new IllegalArgumentException(
                    "stopPrice must be strictly positive when specified");
        }
    }

    /** Convenience constructor defaulting {@code status} to {@link OrderStatus#NEW}. */
    public OrderAcceptedEvent(
            UUID eventId,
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
                eventId,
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
                OrderStatus.NEW);
    }

    /**
     * Convenience constructor accepting symbol as String and defaulting {@code status} to {@link
     * OrderStatus#NEW}.
     */
    public OrderAcceptedEvent(
            UUID eventId,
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
                eventId,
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
                OrderStatus.NEW);
    }
}
