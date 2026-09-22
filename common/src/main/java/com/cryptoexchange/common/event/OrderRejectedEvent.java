package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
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
 * @param quantity order quantity attempted
 * @param reasonCode programmatic error code (e.g. CIRCUIT_BREAKER_TRIGGERED)
 * @param reasonMessage descriptive explanation of rejection
 */
public record OrderRejectedEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull OrderSide side,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        @NotNull ErrorCode reasonCode,
        String reasonMessage)
        implements DomainEvent {

    /**
     * Convenience constructor accepting string reasonCode.
     *
     * @param eventId event UUID
     * @param timestamp event instant
     * @param traceId trace correlation ID
     * @param orderId order UUID
     * @param userId user UUID
     * @param symbol trading pair symbol
     * @param side BUY or SELL
     * @param price order price
     * @param quantity order quantity
     * @param reasonCode string representation of domain error code
     * @param reasonMessage human-readable reason message
     */
    public OrderRejectedEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String symbol,
            OrderSide side,
            BigDecimal price,
            BigDecimal quantity,
            String reasonCode,
            String reasonMessage) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                symbol,
                side,
                price,
                quantity,
                ErrorCode.valueOf(
                        Objects.requireNonNull(reasonCode, "reasonCode must not be null")),
                reasonMessage);
    }
}
