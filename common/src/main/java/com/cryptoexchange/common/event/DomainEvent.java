package com.cryptoexchange.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Common sealed domain event interface implemented by all core platform event records.
 *
 * <p>Enables Java 21 compile-time exhaustiveness checking in pattern matching switches.
 */
public sealed interface DomainEvent
        permits OrderPlacedEvent,
                OrderAcceptedEvent,
                OrderCancelledEvent,
                OrderRejectedEvent,
                OrderExpiredEvent,
                OrderTriggeredEvent,
                TradeExecutedEvent,
                TickerUpdateEvent,
                CandleUpdateEvent {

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
