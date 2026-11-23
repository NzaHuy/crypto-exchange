package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.TokenBucketLimit;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Deep module executing an atomic Redis Token Bucket Lua script for authenticated request rate
 * limiting. Adheres to Hybrid Fail-Safe semantics: - Mutating orders (failClosed = true): throws
 * exception on Redis outage, leading to HTTP 503. - General queries (failClosed = false): fails
 * open on Redis outage with logged warning.
 */
@Component
public class RedisTokenBucketRateLimiter implements UserRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenBucketRateLimiter.class);

    private static final int SCRIPT_INDEX_ALLOWED = 0;
    private static final int SCRIPT_INDEX_LIMIT = 1;
    private static final int SCRIPT_INDEX_REMAINING = 2;
    private static final int SCRIPT_INDEX_RESET_EPOCH = 3;
    private static final int SCRIPT_INDEX_RETRY_AFTER = 4;
    private static final int SCRIPT_RESPONSE_SIZE = 5;

    private final ReactiveStringRedisTemplate redisTemplate;

    @SuppressWarnings("rawtypes")
    private final RedisScript<List> script;

    public RedisTokenBucketRateLimiter(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script =
                RedisScript.of(
                        new ClassPathResource("scripts/token_bucket_rate_limiter.lua"), List.class);
    }

    @Override
    public Mono<RateLimitResult> tryAcquire(
            RateLimitAction action, String userId, TokenBucketLimit limit, boolean failClosed) {
        String actionKey = (action != null) ? action.actionKey() : "general";
        String tokensKey = "rl:{user:" + actionKey + ":{" + userId + "}}:tokens";
        String timestampKey = "rl:{user:" + actionKey + ":{" + userId + "}}:ts";

        List<String> keys = List.of(tokensKey, timestampKey);
        List<String> args =
                List.of(
                        String.valueOf(limit.replenishRate()),
                        String.valueOf(limit.burstCapacity()),
                        "1");

        return redisTemplate
                .execute(script, keys, args)
                .next()
                .timeout(Duration.ofMillis(2000))
                .map(rawList -> mapResult(rawList, limit))
                .onErrorResume(
                        ex -> {
                            if (failClosed) {
                                log.error(
                                        "Redis token bucket rate limiter failed for action={} userId={} (failClosed=true): {}",
                                        action,
                                        userId,
                                        ex.getMessage());
                                return Mono.error(
                                        new RedisRateLimiterException(
                                                "Redis rate limiter unavailable", ex));
                            } else {
                                log.warn(
                                        "Redis token bucket rate limiter failed for action={} userId={} (failOpen=true): {}",
                                        action,
                                        userId,
                                        ex.getMessage());
                                return Mono.just(RateLimitResult.allowAll(limit));
                            }
                        })
                .defaultIfEmpty(RateLimitResult.allowAll(limit));
    }

    @SuppressWarnings("rawtypes")
    private RateLimitResult mapResult(List rawList, TokenBucketLimit limit) {
        if (rawList == null || rawList.size() < SCRIPT_RESPONSE_SIZE) {
            return RateLimitResult.allowAll(limit);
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
