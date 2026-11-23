package com.cryptoexchange.gateway.ratelimit;

/**
 * Exception thrown when the Redis rate limiter infrastructure fails on a critical fail-closed path.
 */
public class RedisRateLimiterException extends RuntimeException {

    public RedisRateLimiterException(String message, Throwable cause) {
        super(message, cause);
    }
}
