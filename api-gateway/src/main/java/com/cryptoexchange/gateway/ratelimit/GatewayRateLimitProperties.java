package com.cryptoexchange.gateway.ratelimit;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for API Gateway rate limiting.
 *
 * @param enabled master switch for rate limiting
 * @param auth rate limit definitions for auth endpoints
 * @param trustedProxies list of trusted upstream proxy IP addresses
 */
@ConfigurationProperties(prefix = "gateway.rate-limit")
public record GatewayRateLimitProperties(
        boolean enabled, AuthRateLimit auth, List<String> trustedProxies) {

    public GatewayRateLimitProperties {
        trustedProxies = (trustedProxies != null) ? List.copyOf(trustedProxies) : List.of();
    }

    public record AuthRateLimit(EndpointLimit login, EndpointLimit register) {}

    public record EndpointLimit(int limit, int windowSeconds) {}
}
