package com.cryptoexchange.gateway.websocket.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuration properties for Gateway WebSocket subscriptions and buffering. */
@ConfigurationProperties(prefix = "gateway.websocket")
public record GatewayWebSocketProperties(
        @DefaultValue("50") int maxSubscriptionsPerConnection,
        @DefaultValue("512") int bufferCapacity) {

    public static final int DEFAULT_MAX_SUBSCRIPTIONS = 50;
    public static final int MAX_ALLOWED_SUBSCRIPTIONS = 1000;
    public static final int DEFAULT_BUFFER_CAPACITY = 512;
    public static final int MAX_ALLOWED_BUFFER_CAPACITY = 65536;

    public GatewayWebSocketProperties {
        if (maxSubscriptionsPerConnection <= 0
                || maxSubscriptionsPerConnection > MAX_ALLOWED_SUBSCRIPTIONS) {
            maxSubscriptionsPerConnection = DEFAULT_MAX_SUBSCRIPTIONS;
        }
        if (bufferCapacity <= 0 || bufferCapacity > MAX_ALLOWED_BUFFER_CAPACITY) {
            bufferCapacity = DEFAULT_BUFFER_CAPACITY;
        }
    }
}
