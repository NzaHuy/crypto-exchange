package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.EndpointLimit;
import java.time.Instant;

/**
 * Immutable outcome of a rate limiting quota evaluation.
 *
 * @param allowed whether the request is permitted to proceed
 * @param limit the total quota limit configured for the window
 * @param remaining the remaining quota tokens available in the current window
 * @param resetTimeEpochSeconds Unix epoch timestamp in seconds when quota resets
 * @param retryAfterSeconds number of seconds the client must wait before retrying (0 if allowed)
 */
public record RateLimitResult(
        boolean allowed,
        long limit,
        long remaining,
        long resetTimeEpochSeconds,
        long retryAfterSeconds) {

    /**
     * Creates a fallback allowed result (Fail-Open) when rate limiting infrastructure is degraded.
     *
     * @param endpointLimit configured endpoint rate limit specifications
     * @return permissive RateLimitResult
     */
    public static RateLimitResult allowAll(EndpointLimit endpointLimit) {
        long resetTime = Instant.now().getEpochSecond() + endpointLimit.windowSeconds();
        return new RateLimitResult(
                true, endpointLimit.limit(), endpointLimit.limit(), resetTime, 0);
    }
}
