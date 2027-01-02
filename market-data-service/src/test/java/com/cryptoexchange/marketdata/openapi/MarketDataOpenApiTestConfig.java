package com.cryptoexchange.marketdata.openapi;

import com.cryptoexchange.marketdata.controller.DepthController;
import com.cryptoexchange.marketdata.controller.KlineController;
import com.cryptoexchange.marketdata.controller.TickerController;
import com.cryptoexchange.marketdata.controller.TradeController;
import com.cryptoexchange.marketdata.exception.GlobalExceptionHandler;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Lightweight Spring MVC test configuration loading real Spring Boot auto-configuration (including
 * {@code openapi-common} and Springdoc) alongside all Market Data controllers while excluding
 * database, Redis, Flyway, and Kafka infrastructure.
 */
@Configuration
@EnableAutoConfiguration(
        exclude = {
            DataSourceAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            FlywayAutoConfiguration.class,
            RedisAutoConfiguration.class,
            RedisRepositoriesAutoConfiguration.class,
            KafkaAutoConfiguration.class
        })
@Import({
    TickerController.class,
    TradeController.class,
    KlineController.class,
    DepthController.class,
    GlobalExceptionHandler.class
})
class MarketDataOpenApiTestConfig {}
