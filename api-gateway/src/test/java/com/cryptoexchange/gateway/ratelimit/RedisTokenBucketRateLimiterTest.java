package com.cryptoexchange.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.TokenBucketLimit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;

class RedisTokenBucketRateLimiterTest {

    private ReactiveStringRedisTemplate redisTemplate;
    private RedisTokenBucketRateLimiter rateLimiter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(ReactiveStringRedisTemplate.class);
        rateLimiter = new RedisTokenBucketRateLimiter(redisTemplate);
    }

    private static final TokenBucketLimit ORDERS_LIMIT = new TokenBucketLimit(10, 10);
    private static final TokenBucketLimit GENERAL_LIMIT = new TokenBucketLimit(20, 60);

    @Test
    @DisplayName("Should return allowed RateLimitResult when token bucket has capacity")
    @SuppressWarnings("unchecked")
    void tryAcquire_allowed_returnsAllowedResult() {
        List<Object> scriptOutput = List.of(1L, 10L, 9L, 1730000001L, 0L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.just(scriptOutput));

        RateLimitResult result =
                rateLimiter
                        .tryAcquire(RateLimitAction.ORDERS, "user-123", ORDERS_LIMIT, true)
                        .block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isTrue();
        assertThat(result.limit()).isEqualTo(10);
        assertThat(result.remaining()).isEqualTo(9);
        assertThat(result.resetTimeEpochSeconds()).isEqualTo(1730000001L);
        assertThat(result.retryAfterSeconds()).isEqualTo(0);
    }

    @Test
    @DisplayName("Should return rejected RateLimitResult when token bucket is exhausted")
    @SuppressWarnings("unchecked")
    void tryAcquire_exhausted_returnsRejectedResult() {
        List<Object> scriptOutput = List.of(0L, 10L, 0L, 1730000001L, 1L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.just(scriptOutput));

        RateLimitResult result =
                rateLimiter
                        .tryAcquire(RateLimitAction.ORDERS, "user-123", ORDERS_LIMIT, true)
                        .block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isFalse();
        assertThat(result.limit()).isEqualTo(10);
        assertThat(result.remaining()).isEqualTo(0);
        assertThat(result.resetTimeEpochSeconds()).isEqualTo(1730000001L);
        assertThat(result.retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "Should fail-closed and throw RedisRateLimiterException on Redis error when failClosed=true")
    @SuppressWarnings("unchecked")
    void tryAcquire_redisException_failClosed_throwsException() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.error(new RuntimeException("Redis cluster unavailable")));

        assertThatThrownBy(
                        () ->
                                rateLimiter
                                        .tryAcquire(
                                                RateLimitAction.ORDERS,
                                                "user-123",
                                                ORDERS_LIMIT,
                                                true)
                                        .block())
                .isInstanceOf(RedisRateLimiterException.class)
                .hasMessageContaining("Redis rate limiter unavailable");
    }

    @Test
    @DisplayName("Should fail-open permissively on Redis error when failClosed=false")
    @SuppressWarnings("unchecked")
    void tryAcquire_redisException_failOpen_returnsAllowedResult() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.error(new RuntimeException("Redis connection timed out")));

        RateLimitResult result =
                rateLimiter
                        .tryAcquire(RateLimitAction.GENERAL, "user-123", GENERAL_LIMIT, false)
                        .block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isTrue();
        assertThat(result.limit()).isEqualTo(60);
        assertThat(result.remaining()).isEqualTo(60);
        assertThat(result.retryAfterSeconds()).isEqualTo(0);
    }

    @Test
    @DisplayName("Should default to general action key when action is null")
    @SuppressWarnings("unchecked")
    void tryAcquire_nullAction_defaultsToGeneral() {
        List<Object> scriptOutput = List.of(1L, 60L, 59L, 1730000003L, 0L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.just(scriptOutput));

        RateLimitResult result =
                rateLimiter.tryAcquire(null, "user-123", GENERAL_LIMIT, false).block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isTrue();
        assertThat(result.limit()).isEqualTo(60);
    }
}
