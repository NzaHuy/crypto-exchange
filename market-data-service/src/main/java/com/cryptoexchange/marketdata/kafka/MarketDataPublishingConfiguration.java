package com.cryptoexchange.marketdata.kafka;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods = false)
class MarketDataPublishingConfiguration {

    @Bean
    ThreadPoolTaskExecutor marketDataPublishingExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        // One worker preserves the order of submitted ticks. A full queue rejects new ticks.
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(128);
        executor.setThreadNamePrefix("marketdata-kafka-");
        return executor;
    }
}
