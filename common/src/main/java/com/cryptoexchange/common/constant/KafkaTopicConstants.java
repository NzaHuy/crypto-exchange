package com.cryptoexchange.common.constant;

/** Canonical Kafka topic names used across services for event-driven messaging. */
public final class KafkaTopicConstants {

    /** Order placement and cancellation commands routed to the matching engine. */
    public static final String ORDER_COMMANDS = "trading.order-commands";

    /** Order lifecycle events emitted by the matching engine and trading service. */
    public static final String ORDER_EVENTS = "trading.order-events";

    /** Trade execution events carrying full maker and taker snapshots. */
    public static final String TRADES = "trading.trades";

    /** Market data ticks including real-time ticker and candlestick updates. */
    public static final String MARKET_DATA_TICKS = "marketdata.ticks";

    private KafkaTopicConstants() {
        // Prevent instantiation of constant utility class
    }
}
