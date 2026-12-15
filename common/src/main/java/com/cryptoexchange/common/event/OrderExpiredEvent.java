package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Event emitted when an order expires due to time-in-force policies (e.g. IOC/FOK unfilled
 * portion).
 *
 * <p>Contains side, price, remaining quantity, and quote amount to enable zero-lookup fund release
 * in Wallet Service.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the expired order
 * @param userId ID of the user who owns the order
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param price order price (null for pure MARKET orders)
 * @param remainingQuantity remaining unfilled quantity to be released in wallet
 * @param quoteAmount held quote currency amount to release (for BUY orders); null if not applicable
 * @param filledQuantity total base quantity filled before termination; null in legacy events
 */
public record OrderExpiredEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotNull @Valid Symbol symbol,
        @NotNull OrderSide side,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal remainingQuantity,
        @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quoteAmount,
        @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal filledQuantity)
        implements DomainEvent, OrderTerminationEvent {

    /** Compact constructor enforcing expiration invariants. */
    public OrderExpiredEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(orderId, "orderId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(side, "side must not be null");
        Objects.requireNonNull(remainingQuantity, "remainingQuantity must not be null");

        if (filledQuantity != null && filledQuantity.signum() < 0) {
            throw new IllegalArgumentException("filledQuantity must not be negative");
        }
        if (remainingQuantity.signum() < 0) {
            throw new IllegalArgumentException("remainingQuantity must not be negative");
        }
        if (price != null && price.signum() <= 0) {
            throw new IllegalArgumentException("price must be strictly positive when specified");
        }
        if (quoteAmount != null && quoteAmount.signum() < 0) {
            throw new IllegalArgumentException("quoteAmount must not be negative when specified");
        }
    }

    /** Creates a termination event without a cumulative fill, as in the original event format. */
    public OrderExpiredEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            Symbol symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal remainingQuantity,
            BigDecimal quoteAmount) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                symbol,
                side,
                price,
                remainingQuantity,
                quoteAmount,
                null);
    }

    /** Convenience constructor accepting symbol as String. */
    public OrderExpiredEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal remainingQuantity,
            BigDecimal quoteAmount) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                Symbol.of(symbol),
                side,
                price,
                remainingQuantity,
                quoteAmount);
    }
}
