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

    /** Authoritative post-commit balance update events emitted by wallet service. */
    public static final String BALANCE_EVENTS = "wallet.balance-events";

    /** Standard suffix appended to topic names for Dead Letter Topics (DLT/DLQ). */
    public static final String DLT_SUFFIX = ".DLT";

    /**
     * Resolves the canonical Dead Letter Topic (DLT) name for a given base topic.
     *
     * @param baseTopic canonical topic name
     * @return DLT topic name (e.g. "trading.order-commands.DLT")
     */
    public static String dltTopic(String baseTopic) {
        return baseTopic + DLT_SUFFIX;
    }

    private KafkaTopicConstants() {
        // Prevent instantiation of constant utility class
    }
}
