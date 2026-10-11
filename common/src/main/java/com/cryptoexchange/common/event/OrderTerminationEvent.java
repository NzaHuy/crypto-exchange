package com.cryptoexchange.common.event;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Common sealed sub-interface implemented by order lifecycle termination events.
 *
 * <p>Enables zero-lookup fund release and uniform termination event handling in Wallet Service.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.PROPERTY,
        property = "eventType")
@JsonSubTypes({
    @JsonSubTypes.Type(value = OrderCancelledEvent.class, name = "ORDER_CANCELLED"),
    @JsonSubTypes.Type(value = OrderRejectedEvent.class, name = "ORDER_REJECTED"),
    @JsonSubTypes.Type(value = OrderExpiredEvent.class, name = "ORDER_EXPIRED")
})
public sealed interface OrderTerminationEvent
        permits OrderCancelledEvent, OrderExpiredEvent, OrderRejectedEvent {

    /**
     * Unique identifier for this event.
     *
     * @return unique event UUID
     */
    UUID eventId();

    /**
     * Timestamp when the event occurred in UTC.
     *
     * @return creation instant
     */
    Instant timestamp();

    /**
     * Distributed tracing identifier for correlation across services.
     *
     * @return trace identifier string, or null if unassigned
     */
    String traceId();

    /**
     * ID of the terminated order.
     *
     * @return order UUID
     */
    UUID orderId();

    /**
     * ID of the user who owns the order.
     *
     * @return user UUID
     */
    UUID userId();

    /**
     * Trading pair symbol.
     *
     * @return symbol
     */
    Symbol symbol();

    /**
     * Order side (BUY or SELL).
     *
     * @return order side
     */
    OrderSide side();

    /**
     * Limit price; null for pure MARKET orders.
     *
     * @return price or null
     */
    BigDecimal price();

    /**
     * Remaining unfilled quantity to be released in wallet.
     *
     * @return remaining quantity
     */
    BigDecimal remainingQuantity();

    /**
     * Held quote currency amount to release (for BUY orders); null if not applicable.
     *
     * @return quote amount or null
     */
    BigDecimal quoteAmount();
}
