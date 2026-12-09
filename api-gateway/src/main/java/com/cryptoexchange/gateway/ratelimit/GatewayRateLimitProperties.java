package com.cryptoexchange.gateway.ratelimit;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for API Gateway rate limiting.
 *
 * @param enabled master switch for rate limiting
 * @param auth rate limit definitions for auth endpoints
 * @param authenticated rate limit definitions for authenticated endpoints
 * @param trustedProxies list of trusted upstream proxy IP addresses
 */
@ConfigurationProperties(prefix = "gateway.rate-limit")
public record GatewayRateLimitProperties(
        boolean enabled,
        AuthRateLimit auth,
        AuthenticatedRateLimit authenticated,
        List<String> trustedProxies) {

    public GatewayRateLimitProperties {
        trustedProxies = (trustedProxies != null) ? List.copyOf(trustedProxies) : List.of();
        if (authenticated == null) {
            authenticated = new AuthenticatedRateLimit(null, null);
        }
    }

    public record AuthRateLimit(
            EndpointLimit login, EndpointLimit register, EndpointLimit twoFactor) {}

    public record EndpointLimit(int limit, int windowSeconds) {}

    public record AuthenticatedRateLimit(TokenBucketLimit orders, TokenBucketLimit general) {
        public AuthenticatedRateLimit {
            if (orders == null) {
                orders = new TokenBucketLimit(10, 10);
            }
            if (general == null) {
                general = new TokenBucketLimit(20, 60);
            }
        }
    }

    public record TokenBucketLimit(int replenishRate, int burstCapacity) {
        public TokenBucketLimit {
            if (replenishRate <= 0) {
                replenishRate = 1;
            }
            if (burstCapacity <= 0) {
                burstCapacity = replenishRate;
            }
        }
    }
}
