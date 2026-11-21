package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.TokenBucketLimit;
import reactor.core.publisher.Mono;

/** Contract for evaluating user-based token bucket rate limiting. */
public interface UserRateLimiter {

    /**
     * Attempts to acquire a quota token for the specified user and action.
     *
     * @param action domain action (ORDERS or GENERAL)
     * @param userId verified user identifier
     * @param limit token bucket specifications
     * @param failClosed true to reject with error on Redis outage, false to fail open
     * @return Mono emitting RateLimitResult
     */
    Mono<RateLimitResult> tryAcquire(
            RateLimitAction action, String userId, TokenBucketLimit limit, boolean failClosed);
}
