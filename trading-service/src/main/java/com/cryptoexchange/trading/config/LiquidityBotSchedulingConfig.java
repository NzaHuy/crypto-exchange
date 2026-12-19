package com.cryptoexchange.trading.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables scheduled execution for the liquidity seeder bot when it is enabled. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "trading.liquidity-bot", name = "enabled", havingValue = "true")
public class LiquidityBotSchedulingConfig {}
