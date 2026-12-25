package com.cryptoexchange.common.event;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;
import java.util.UUID;

/**
 * Common sealed domain event interface implemented by all core platform event records.
 *
 * <p>Enables Java 21 compile-time exhaustiveness checking in pattern matching switches and
 * polymorphic JSON deserialization across multiplexed Kafka topics.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.PROPERTY,
        property = "eventType")
@JsonSubTypes({
    @JsonSubTypes.Type(value = OrderAcceptedEvent.class, name = "ORDER_ACCEPTED"),
    @JsonSubTypes.Type(value = OrderCancelledEvent.class, name = "ORDER_CANCELLED"),
    @JsonSubTypes.Type(value = OrderRejectedEvent.class, name = "ORDER_REJECTED"),
    @JsonSubTypes.Type(value = OrderExpiredEvent.class, name = "ORDER_EXPIRED"),
    @JsonSubTypes.Type(value = OrderTriggeredEvent.class, name = "ORDER_TRIGGERED"),
    @JsonSubTypes.Type(value = TradeExecutedEvent.class, name = "TRADE_EXECUTED"),
    @JsonSubTypes.Type(value = TickerUpdateEvent.class, name = "TICKER_UPDATE"),
    @JsonSubTypes.Type(value = CandleUpdateEvent.class, name = "CANDLE_UPDATE"),
    @JsonSubTypes.Type(value = DepthUpdateEvent.class, name = "DEPTH_UPDATE"),
    @JsonSubTypes.Type(value = BalanceUpdatedEvent.class, name = "BALANCE_UPDATED")
})
public sealed interface DomainEvent
        permits OrderAcceptedEvent,
                OrderCancelledEvent,
                OrderRejectedEvent,
                OrderExpiredEvent,
                OrderTriggeredEvent,
                TradeExecutedEvent,
                TickerUpdateEvent,
                CandleUpdateEvent,
                DepthUpdateEvent,
                BalanceUpdatedEvent {

    /**
     * Unique identifier for this event, used for consumer deduplication (idempotency).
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
}
