package com.cryptoexchange.wallet.config;

import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/** Settlement retries financial events without acknowledging or skipping failed records. */
@Configuration(proxyBeanMethods = false)
public class SettlementKafkaConfig {

    @Bean
    DefaultErrorHandler settlementErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(250L, 2.0);
        backOff.setMaxInterval(5_000L);
        DefaultErrorHandler handler = new DefaultErrorHandler(backOff);
        handler.setClassifications(Map.of(), true);
        handler.setCommitRecovered(false);
        return handler;
    }
}
