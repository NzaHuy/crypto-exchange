package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.config.PriceProtectionProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class RedisReferencePriceProviderTest {

    private static final Symbol BTC_USDT = Symbol.of("BTC_USDT");
    private static final String TICKER_KEY = "ticker:BTC_USDT";
    private static final Instant NOW = Instant.parse("2026-12-13T01:00:00Z");

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    private SimpleMeterRegistry meterRegistry;
    private RedisReferencePriceProvider provider;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        meterRegistry = new SimpleMeterRegistry();
        PriceProtectionProperties properties =
                new PriceProtectionProperties(true, new BigDecimal("10"), Duration.ofSeconds(60));
        Clock fixedClock = Clock.fixed(NOW, ZoneOffset.UTC);
        provider =
                new RedisReferencePriceProvider(
                        redisTemplate,
                        new ObjectMapper(),
                        properties,
                        Optional.of(fixedClock),
                        Optional.of(meterRegistry));
    }

    @Test
    @DisplayName("Returns ReferencePriceSnapshot when ticker key exists and timestamp is fresh")
    void shouldReturnSnapshotWhenFresh() {
        long freshTs = NOW.minusSeconds(10).toEpochMilli();
        String json =
                "{\"symbol\":\"BTC_USDT\",\"lastPrice\":\"50000.00\","
                        + "\"bestBid\":\"49999.00\",\"timestamp\":"
                        + freshTs
                        + "}";
        when(valueOperations.get(TICKER_KEY)).thenReturn(json);

        ReferencePriceSnapshot snapshot = provider.getReferencePrice(BTC_USDT);

        assertThat(snapshot.lastPrice()).isEqualByComparingTo("50000.00");
        assertThat(snapshot.timestamp()).isEqualTo(Instant.ofEpochMilli(freshTs));
    }

    @Test
    @DisplayName("Fails closed with 503 SERVICE_UNAVAILABLE when ticker key is missing")
    void shouldFailClosedWhenKeyMissing() {
        when(valueOperations.get(TICKER_KEY)).thenReturn(null);

        assertThatThrownBy(() -> provider.getReferencePrice(BTC_USDT))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.price_protection.unavailable", "reason", "missing")
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("Fails closed with 503 SERVICE_UNAVAILABLE when ticker timestamp is stale")
    void shouldFailClosedWhenStale() {
        long staleTs = NOW.minusSeconds(61).toEpochMilli();
        String json =
                "{\"symbol\":\"BTC_USDT\",\"lastPrice\":\"50000.00\",\"timestamp\":"
                        + staleTs
                        + "}";
        when(valueOperations.get(TICKER_KEY)).thenReturn(json);

        assertThatThrownBy(() -> provider.getReferencePrice(BTC_USDT))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

        assertThat(
                        meterRegistry
                                .counter("trading.price_protection.unavailable", "reason", "stale")
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName(
            "Fails closed with 503 SERVICE_UNAVAILABLE when ticker payload is malformed or non-positive")
    void shouldFailClosedWhenPayloadInvalid() {
        long freshTs = NOW.minusSeconds(5).toEpochMilli();
        when(valueOperations.get(TICKER_KEY))
                .thenReturn("{\"lastPrice\":\"0\",\"timestamp\":" + freshTs + "}");

        assertThatThrownBy(() -> provider.getReferencePrice(BTC_USDT))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.price_protection.unavailable", "reason", "invalid")
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    @DisplayName("Fails closed with 503 SERVICE_UNAVAILABLE when Redis throws an exception")
    void shouldFailClosedWhenRedisErrors() {
        when(valueOperations.get(TICKER_KEY))
                .thenThrow(new RedisConnectionFailureException("Redis down"));

        assertThatThrownBy(() -> provider.getReferencePrice(BTC_USDT))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

        assertThat(
                        meterRegistry
                                .counter(
                                        "trading.price_protection.unavailable",
                                        "reason",
                                        "redis_error")
                                .count())
                .isEqualTo(1.0);
    }
}
