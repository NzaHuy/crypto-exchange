package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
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
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal remainingQuantity,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quoteAmount)
        implements DomainEvent, OrderTerminationEvent {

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
