package com.cryptoexchange.trading.kafka;

import com.cryptoexchange.trading.domain.OutboxEvent;
import java.time.Duration;

/** Boundary for synchronously publishing a single outbox event to Kafka and awaiting broker ack. */
public interface OutboxKafkaSender {

    /**
     * Publishes the given outbox event to its target topic and partition key, blocking until the
     * Kafka broker acknowledges receipt or the timeout expires.
     *
     * @param event outbox event to publish
     * @param timeout maximum wait time for broker acknowledgment
     * @throws Exception if Kafka publication fails, times out, or is interrupted
     */
    void send(OutboxEvent event, Duration timeout) throws Exception;
}
