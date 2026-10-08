package com.cryptoexchange.gateway.websocket.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Configuration enabling Gateway WebSocket properties. */
@Configuration
@EnableConfigurationProperties(GatewayWebSocketProperties.class)
public class GatewayWebSocketConfiguration {}
