package com.cryptoexchange.common.command;

import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;
import java.util.UUID;

/**
 * Common sealed command interface implemented by commands sent to the matching engine.
 *
 * <p>Enables Java 21 compile-time exhaustiveness checking and polymorphic JSON deserialization on
 * the {@code trading.order-commands} Kafka topic.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.PROPERTY,
        property = "commandType")
@JsonSubTypes({
    @JsonSubTypes.Type(value = PlaceOrderCommand.class, name = "PLACE_ORDER"),
    @JsonSubTypes.Type(value = CancelOrderCommand.class, name = "CANCEL_ORDER")
})
public sealed interface OrderCommand permits PlaceOrderCommand, CancelOrderCommand {

    /**
     * Unique identifier for this command, used for idempotency and deduplication.
     *
     * @return unique command UUID
     */
    UUID commandId();

    /**
     * Timestamp when the command was issued in UTC.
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
     * ID of the order being placed or cancelled.
     *
     * @return order UUID
     */
    UUID orderId();

    /**
     * ID of the user issuing the command.
     *
     * @return user UUID
     */
    UUID userId();

    /**
     * Trading pair symbol (e.g. BTC_USDT).
     *
     * @return symbol value object
     */
    Symbol symbol();
}
