package com.cryptoexchange.trading.domain;

/** Lifecycle states of a transactional outbox event awaiting Kafka publication. */
public enum OutboxEventStatus {
    PENDING,
    PUBLISHED,
    FAILED
}
