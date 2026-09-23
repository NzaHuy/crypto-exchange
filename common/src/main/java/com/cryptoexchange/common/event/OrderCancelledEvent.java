package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.CancellationReason;
import com.cryptoexchange.common.enums.OrderSide;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when a resting order is cancelled by user request or administrative action.
 *
 * <p>Contains side, price, remaining quantity, and quote amount to enable zero-lookup fund release
 * in Wallet Service.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the cancelled order
 * @param userId ID of the user who owns the order
 * @param symbol trading pair symbol
 * @param side BUY or SELL
 * @param price order price (null for pure MARKET orders)
 * @param remainingQuantity remaining unfilled quantity to be released in wallet
 * @param quoteAmount held quote currency amount to release (for BUY orders); null if not applicable
 * @param reason typed reason for cancellation
 */
public record OrderCancelledEvent(
        @NotNull UUID eventId,
        @NotNull Instant timestamp,
        String traceId,
        @NotNull UUID orderId,
        @NotNull UUID userId,
        @NotBlank String symbol,
        @NotNull OrderSide side,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price,
        @NotNull @PositiveOrZero @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal remainingQuantity,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quoteAmount,
        @NotNull CancellationReason reason)
        implements DomainEvent {}
