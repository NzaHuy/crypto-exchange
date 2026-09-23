package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.ErrorCode;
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
 * Event emitted when an order fails engine validation or market protection rules (e.g. circuit
 * breaker).
 *
 * <p>Carries side, price, and quantity to enable zero-lookup hold release in Wallet Service.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the rejected order
 * @param userId ID of the user who placed the order
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param price order price (null for pure MARKET orders)
 * @param remainingQuantity submitted order quantity to be released in wallet
 * @param quoteAmount held quote currency amount to release (for BUY orders); null if not applicable
 * @param reasonCode programmatic error code (e.g. CIRCUIT_BREAKER_TRIGGERED)
 * @param reasonMessage descriptive explanation of rejection
 */
public record OrderRejectedEvent(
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
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quoteAmount,
        @NotNull ErrorCode reasonCode,
        String reasonMessage)
        implements DomainEvent, OrderTerminationEvent {

    /** Convenience constructor accepting symbol as String. */
    public OrderRejectedEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal remainingQuantity,
            BigDecimal quoteAmount,
            ErrorCode reasonCode,
            String reasonMessage) {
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
                quoteAmount,
                reasonCode,
                reasonMessage);
    }
}
