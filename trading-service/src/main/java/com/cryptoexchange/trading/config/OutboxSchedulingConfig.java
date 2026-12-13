package com.cryptoexchange.trading.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables scheduled execution for the outbox polling publisher when outbox relay is active. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        prefix = "trading.outbox",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public class OutboxSchedulingConfig {}
