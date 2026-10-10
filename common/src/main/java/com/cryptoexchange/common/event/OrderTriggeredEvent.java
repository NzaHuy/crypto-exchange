package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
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
 * Event emitted when a conditional STOP_LIMIT order crosses its trigger price and transitions to
 * active LIMIT.
 *
 * <p>Carries complete order specifications to enable zero-lookup database synchronization and
 * real-time WebSocket order book broadcast.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the triggered order
 * @param userId ID of the user who owns the order
 * @param clientOrderId optional client-assigned tracking ID
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param price resulting active limit price placed on the order book
 * @param quantity total order quantity
 * @param timeInForce GTC, IOC, or FOK
 * @param stopPrice activation trigger price that was crossed
 * @param status resulting order lifecycle status (typically TRIGGERED)
 */
public record OrderTriggeredEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        String clientOrderId,
        @NotNull @Valid Symbol symbol,
        @NotNull OrderSide side,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        @NotNull TimeInForce timeInForce,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @NotNull OrderStatus status)
        implements DomainEvent, OrderSpecification {

    /** Compact constructor enforcing trigger invariants. */
    public OrderTriggeredEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(price, "price must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(timeInForce, "timeInForce must not be null");
        Objects.requireNonNull(stopPrice, "stopPrice must not be null");
        Objects.requireNonNull(status, "status must not be null");

        if (price.signum() <= 0) {
            throw new IllegalArgumentException("price must be strictly positive");
        }
        if (quantity.signum() <= 0) {
            throw new IllegalArgumentException("quantity must be strictly positive");
        }
        if (stopPrice.signum() <= 0) {
            throw new IllegalArgumentException("stopPrice must be strictly positive");
        }
    }

    /**
     * Convenience constructor defaulting {@code status} to {@link OrderStatus#TRIGGERED} and {@code
     * timeInForce} to GTC, accepting symbol as Symbol.
     */
    public OrderTriggeredEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal quantity,
            BigDecimal stopPrice) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                null,
                symbol,
                side,
                price,
                quantity,
                TimeInForce.GTC,
                stopPrice,
                OrderStatus.TRIGGERED);
    }

    /**
     * Convenience constructor defaulting {@code status} to {@link OrderStatus#TRIGGERED} and {@code
     * timeInForce} to GTC, accepting symbol as String.
     */
    public OrderTriggeredEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal quantity,
            BigDecimal stopPrice) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                null,
                Symbol.of(symbol),
                side,
                price,
                quantity,
                TimeInForce.GTC,
                stopPrice,
                OrderStatus.TRIGGERED);
    }
}
