package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.TimeInForce;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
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
 * @param clientOrderId optional client-assigned tracking ID
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param quantity total order quantity
 * @param price resulting active limit price placed on the order book
 * @param timeInForce GTC, IOC, or FOK
 * @param stopPrice activation trigger price that was crossed
 * @param status resulting order lifecycle status (typically NEW)
 */
public record OrderTriggeredEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        String clientOrderId,
        @NotBlank String symbol,
        @NotNull OrderSide side,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull TimeInForce timeInForce,
        @NotNull @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice,
        @NotNull OrderStatus status)
        implements DomainEvent {

    /**
     * Convenience constructor defaulting {@code status} to {@link OrderStatus#NEW} and {@code
     * timeInForce} to GTC.
     */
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
            BigDecimal price) {
        this(
                eventId,
                timestamp,
                traceId,
                orderId,
                userId,
                null,
                symbol,
                side,
                quantity,
                price,
                TimeInForce.GTC,
                stopPrice,
                OrderStatus.NEW);
    }

    /**
     * Alias for {@code price} for backward compatibility.
     *
     * @return active limit price
     */
    @JsonIgnore
    public BigDecimal limitPrice() {
        return price;
    }
}
