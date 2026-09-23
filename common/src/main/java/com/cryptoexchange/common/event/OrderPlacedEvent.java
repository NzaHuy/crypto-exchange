package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Event emitted when a new order is received and validated by the trading service.
 *
 * @param eventId unique event identifier
 * @param timestamp event occurrence instant
 * @param traceId distributed trace identifier
 * @param orderId ID of the placed order
 * @param userId ID of the user who owns the order
 * @param clientOrderId optional client-assigned tracking ID
 * @param symbol trading pair symbol (e.g. BTC_USDT)
 * @param side BUY or SELL
 * @param type LIMIT, MARKET, or STOP_LIMIT
 * @param price limit price; null for pure MARKET orders
 * @param quantity total order quantity
 * @param timeInForce GTC, IOC, or FOK
 * @param stopPrice activation trigger price for STOP_LIMIT orders; null otherwise
 */
public record OrderPlacedEvent(
        @NotNull UUID eventId,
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
        @NotNull TimeInForce timeInForce,
        @Positive @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stopPrice)
        implements DomainEvent {}
