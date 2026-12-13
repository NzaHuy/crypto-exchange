package com.cryptoexchange.gateway.websocket.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuration properties for Gateway WebSocket subscriptions, buffering, and rate limiting. */
@ConfigurationProperties(prefix = "gateway.websocket")
public record GatewayWebSocketProperties(
        @DefaultValue("50") int maxSubscriptionsPerConnection,
        @DefaultValue("512") int bufferCapacity,
        @DefaultValue("5") int maxControlMessagesPerSecond,
        @DefaultValue("30000") long sessionExpirySweepIntervalMs) {

    public static final int DEFAULT_MAX_SUBSCRIPTIONS = 50;
    public static final int MAX_ALLOWED_SUBSCRIPTIONS = 1000;
    public static final int DEFAULT_BUFFER_CAPACITY = 512;
    public static final int MAX_ALLOWED_BUFFER_CAPACITY = 65536;
    public static final int DEFAULT_MAX_CONTROL_MESSAGES_PER_SECOND = 5;
    public static final int MAX_ALLOWED_CONTROL_MESSAGES_PER_SECOND = 100;
    public static final long DEFAULT_SESSION_EXPIRY_SWEEP_INTERVAL_MS = 30_000L;
    public static final long MIN_ALLOWED_SESSION_EXPIRY_SWEEP_INTERVAL_MS = 100L;
    public static final long MAX_ALLOWED_SESSION_EXPIRY_SWEEP_INTERVAL_MS = 300_000L;
    public static final GatewayWebSocketProperties DEFAULT =
            new GatewayWebSocketProperties(
                    DEFAULT_MAX_SUBSCRIPTIONS,
                    DEFAULT_BUFFER_CAPACITY,
                    DEFAULT_MAX_CONTROL_MESSAGES_PER_SECOND,
                    DEFAULT_SESSION_EXPIRY_SWEEP_INTERVAL_MS);

    public GatewayWebSocketProperties {
        if (maxSubscriptionsPerConnection <= 0
                || maxSubscriptionsPerConnection > MAX_ALLOWED_SUBSCRIPTIONS) {
            maxSubscriptionsPerConnection = DEFAULT_MAX_SUBSCRIPTIONS;
        }
        if (bufferCapacity <= 0 || bufferCapacity > MAX_ALLOWED_BUFFER_CAPACITY) {
            bufferCapacity = DEFAULT_BUFFER_CAPACITY;
        }
        if (maxControlMessagesPerSecond <= 0
                || maxControlMessagesPerSecond > MAX_ALLOWED_CONTROL_MESSAGES_PER_SECOND) {
            maxControlMessagesPerSecond = DEFAULT_MAX_CONTROL_MESSAGES_PER_SECOND;
        }
        if (sessionExpirySweepIntervalMs < MIN_ALLOWED_SESSION_EXPIRY_SWEEP_INTERVAL_MS
                || sessionExpirySweepIntervalMs > MAX_ALLOWED_SESSION_EXPIRY_SWEEP_INTERVAL_MS) {
            sessionExpirySweepIntervalMs = DEFAULT_SESSION_EXPIRY_SWEEP_INTERVAL_MS;
        }
    }
}
