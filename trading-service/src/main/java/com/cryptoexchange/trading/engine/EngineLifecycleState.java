package com.cryptoexchange.trading.engine;

/** Lifecycle states of the matching engine during Kafka consumption. */
public enum EngineLifecycleState {
    /**
     * Engine is recovering state from Kafka replay. In this state, outgoing event publishing to
     * Kafka is strictly suppressed.
     */
    RECOVERY,

    /**
     * Engine has caught up to the Kafka High Watermark and is actively processing live orders. In
     * this state, outgoing domain events are published to Kafka.
     */
    ACTIVE
}
