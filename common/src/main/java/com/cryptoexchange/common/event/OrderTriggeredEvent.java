package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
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
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param quantity total order quantity
 * @param stopPrice activation trigger price that was crossed
 * @param limitPrice resulting active limit price placed on the order book
 * @param status resulting order lifecycle status (typically NEW)
 */
public record OrderTriggeredEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull OrderSide side,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal limitPrice,
        @NotNull OrderStatus status)
        implements DomainEvent {

    /** Convenience constructor defaulting {@code status} to {@link OrderStatus#NEW}. */
    public OrderTriggeredEvent(
            UUID eventId,
            Instant timestamp,
            String traceId,
            UUID orderId,
            UUID userId,
            String symbol,
            OrderSide side,
            BigDecimal quantity,
            BigDecimal stopPrice,
            BigDecimal limitPrice) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                symbol,
                side,
                quantity,
                stopPrice,
                limitPrice,
                OrderStatus.NEW);
    }
}
