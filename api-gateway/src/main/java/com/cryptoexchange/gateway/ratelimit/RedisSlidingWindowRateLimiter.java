package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.EndpointLimit;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Deep module executing an atomic Redis Sliding Window Log Lua script for request rate limiting.
 * Adheres to Fail-Open semantics: if Redis is unavailable, requests are permitted to proceed.
 */
@Component
public class RedisSlidingWindowRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisSlidingWindowRateLimiter.class);

    private final ReactiveStringRedisTemplate redisTemplate;

    @SuppressWarnings("rawtypes")
    private final RedisScript<List> script;

    public RedisSlidingWindowRateLimiter(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script =
                RedisScript.of(
                        new ClassPathResource("scripts/sliding_window_rate_limiter.lua"),
                        List.class);
    }

    /**
     * Attempts to acquire quota for the given RateLimitAction and client IP.
     *
     * @param action the target rate limit action
     * @param clientIp the resolved client IP address
     * @param endpointLimit rate limit specifications
     * @return Mono emitting RateLimitResult
     */
    public Mono<RateLimitResult> tryAcquire(
            RateLimitAction action, String clientIp, EndpointLimit endpointLimit) {
        int limit = endpointLimit.limit();
        int windowSeconds = endpointLimit.windowSeconds();
        String actionKey = (action != null) ? action.actionKey() : "unknown";
        String key = "rl:{auth:" + actionKey + ":" + clientIp + "}";
        long nowMs = Instant.now().toEpochMilli();
        long windowMs = windowSeconds * 1000L;
        String requestId = UUID.randomUUID().toString();

        List<String> keys = List.of(key);
        List<String> args =
                List.of(
                        String.valueOf(nowMs),
                        String.valueOf(windowMs),
                        String.valueOf(limit),
                        requestId);

        return redisTemplate
                .execute(script, keys, args)
                .next()
                .timeout(Duration.ofMillis(2000))
                .map(rawList -> mapResult(rawList, endpointLimit))
                .onErrorResume(
                        ex -> {
                            log.warn(
                                    "Redis rate limiter failed for action={} ip={}, failing open:"
                                            + " {}",
                                    action,
                                    clientIp,
                                    ex.getMessage());
                            return Mono.just(RateLimitResult.allowAll(endpointLimit));
                        })
                .defaultIfEmpty(RateLimitResult.allowAll(endpointLimit));
    }

    private static final int SCRIPT_INDEX_ALLOWED = 0;
    private static final int SCRIPT_INDEX_LIMIT = 1;
    private static final int SCRIPT_INDEX_REMAINING = 2;
    private static final int SCRIPT_INDEX_RESET_EPOCH = 3;
    private static final int SCRIPT_INDEX_RETRY_AFTER = 4;
    private static final int SCRIPT_RESPONSE_SIZE = 5;

    @SuppressWarnings("rawtypes")
    private RateLimitResult mapResult(List rawList, EndpointLimit endpointLimit) {
        if (rawList == null || rawList.size() < SCRIPT_RESPONSE_SIZE) {
            return RateLimitResult.allowAll(endpointLimit);
        }

        long allowedVal = toLong(rawList.get(SCRIPT_INDEX_ALLOWED));
        long limitVal = toLong(rawList.get(SCRIPT_INDEX_LIMIT));
        long remainingVal = toLong(rawList.get(SCRIPT_INDEX_REMAINING));
        long resetEpochSec = toLong(rawList.get(SCRIPT_INDEX_RESET_EPOCH));
        long retryAfterSec = toLong(rawList.get(SCRIPT_INDEX_RETRY_AFTER));

        return new RateLimitResult(
                allowedVal == 1L, limitVal, remainingVal, resetEpochSec, retryAfterSec);
    }

    private static long toLong(Object obj) {
        if (obj instanceof Number number) {
            return number.longValue();
        }
        if (obj != null) {
            try {
                return Long.parseLong(obj.toString());
            } catch (NumberFormatException ignored) {
                // fallback to 0
            }
        }
        return 0L;
    }
}
