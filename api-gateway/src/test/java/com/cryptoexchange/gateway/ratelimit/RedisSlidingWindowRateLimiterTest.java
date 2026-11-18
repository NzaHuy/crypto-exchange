package com.cryptoexchange.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.EndpointLimit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;

class RedisSlidingWindowRateLimiterTest {

    private ReactiveStringRedisTemplate redisTemplate;
    private RedisSlidingWindowRateLimiter rateLimiter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(ReactiveStringRedisTemplate.class);
        rateLimiter = new RedisSlidingWindowRateLimiter(redisTemplate);
    }

    private static final EndpointLimit TEST_LIMIT = new EndpointLimit(5, 60);

    @Test
    @DisplayName("Should return allowed RateLimitResult when Redis script grants access")
    @SuppressWarnings("unchecked")
    void tryAcquire_allowed_returnsAllowedResult() {
        List<Object> scriptOutput = List.of(1L, 5L, 4L, 1730000060L, 0L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.just(scriptOutput));

        RateLimitResult result =
                rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.1", TEST_LIMIT).block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isTrue();
        assertThat(result.limit()).isEqualTo(5);
        assertThat(result.remaining()).isEqualTo(4);
        assertThat(result.resetTimeEpochSeconds()).isEqualTo(1730000060L);
        assertThat(result.retryAfterSeconds()).isEqualTo(0);
    }

    @Test
    @DisplayName("Should return rejected RateLimitResult when quota is exhausted")
    @SuppressWarnings("unchecked")
    void tryAcquire_quotaExceeded_returnsRejectedResult() {
        List<Object> scriptOutput = List.of(0L, 5L, 0L, 1730000060L, 45L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.just(scriptOutput));

        RateLimitResult result =
                rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.1", TEST_LIMIT).block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isFalse();
        assertThat(result.limit()).isEqualTo(5);
        assertThat(result.remaining()).isEqualTo(0);
        assertThat(result.resetTimeEpochSeconds()).isEqualTo(1730000060L);
        assertThat(result.retryAfterSeconds()).isEqualTo(45);
    }

    @Test
    @DisplayName("Should fail-open when Redis throws an exception")
    @SuppressWarnings("unchecked")
    void tryAcquire_redisException_failsOpenPermissively() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.error(new RuntimeException("Redis connection refused")));

        RateLimitResult result =
                rateLimiter.tryAcquire(RateLimitAction.LOGIN, "192.168.1.1", TEST_LIMIT).block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isTrue();
        assertThat(result.limit()).isEqualTo(5);
        assertThat(result.remaining()).isEqualTo(5);
        assertThat(result.retryAfterSeconds()).isEqualTo(0);
    }

    @Test
    @DisplayName("Should fall back to unknown action key when action is null")
    @SuppressWarnings("unchecked")
    void tryAcquire_withNullAction_usesUnknownActionKey() {
        List<Object> scriptOutput = List.of(1L, 5L, 4L, 1730000060L, 0L);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyList()))
                .thenReturn(Flux.just(scriptOutput));

        RateLimitResult result = rateLimiter.tryAcquire(null, "192.168.1.1", TEST_LIMIT).block();

        assertThat(result).isNotNull();
        assertThat(result.allowed()).isTrue();
    }
}
