package com.cryptoexchange.gateway.websocket.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuration properties for Gateway WebSocket subscriptions and buffering. */
@ConfigurationProperties(prefix = "gateway.websocket")
public record GatewayWebSocketProperties(
        @DefaultValue("50") int maxSubscriptionsPerConnection,
        @DefaultValue("512") int bufferCapacity) {

    public GatewayWebSocketProperties {
        if (maxSubscriptionsPerConnection <= 0) {
            maxSubscriptionsPerConnection = 50;
        }
        if (bufferCapacity <= 0) {
            bufferCapacity = 512;
        }
    }
}
