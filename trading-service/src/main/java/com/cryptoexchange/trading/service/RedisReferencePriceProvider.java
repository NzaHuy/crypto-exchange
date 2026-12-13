package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.trading.config.PriceProtectionProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Reads external Binance reference prices from Redis {@code ticker:{symbol}} snapshots written by
 * Market Data Service, enforcing freshness ({@code maxAge}) and fail-closed availability semantics.
 */
@Component
public class RedisReferencePriceProvider implements ReferencePriceProvider {

    private static final Logger log = LoggerFactory.getLogger(RedisReferencePriceProvider.class);
    private static final String TICKER_KEY_PREFIX = "ticker:";
    private static final String UNAVAILABLE_COUNTER_NAME = "trading.price_protection.unavailable";
    private static final String TAG_REASON = "reason";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final PriceProtectionProperties properties;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    public RedisReferencePriceProvider(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            PriceProtectionProperties properties,
            Optional<Clock> clock,
            Optional<MeterRegistry> meterRegistry) {
        this.redisTemplate =
                Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.objectMapper =
                Objects.requireNonNull(objectMapper, "objectMapper must not be null").copy();
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock =
                Objects.requireNonNull(clock, "clock must not be null").orElse(Clock.systemUTC());
        this.meterRegistry =
                Objects.requireNonNull(meterRegistry, "meterRegistry must not be null")
                        .orElse(null);
    }

    @Override
    public ReferencePriceSnapshot getReferencePrice(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        String key = TICKER_KEY_PREFIX + symbol.value();
        String rawJson = readFromRedis(key, symbol);
        if (rawJson == null || rawJson.isBlank()) {
            return failUnavailable("missing", symbol);
        }

        TickerSnapshotPayload payload = parsePayload(rawJson, symbol);
        BigDecimal lastPrice = parsePositivePrice(payload.lastPrice(), symbol);
        Instant observedAt = parseTimestamp(payload.timestamp(), symbol);

        Duration age = Duration.between(observedAt, clock.instant());
        if (age.compareTo(properties.maxAge()) > 0) {
            log.warn(
                    "Reference price for {} is stale (age={}s, maxAge={}s)",
                    symbol.value(),
                    age.toSeconds(),
                    properties.maxAge().toSeconds());
            return failUnavailable(
                    "stale",
                    symbol,
                    "Reference price is stale for " + symbol.value() + "; please retry shortly");
        }

        return new ReferencePriceSnapshot(lastPrice, observedAt);
    }

    private String readFromRedis(String key, Symbol symbol) {
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (RuntimeException ex) {
            log.warn(
                    "Redis failure reading reference price for {} [key={}]: {}",
                    symbol.value(),
                    key,
                    ex.getMessage());
            recordUnavailable("redis_error");
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE,
                    "Reference price service temporarily unavailable; please retry shortly");
        }
    }

    private TickerSnapshotPayload parsePayload(String rawJson, Symbol symbol) {
        try {
            return objectMapper.readValue(rawJson, TickerSnapshotPayload.class);
        } catch (JsonProcessingException ex) {
            log.warn("Malformed ticker JSON in Redis for {}: {}", symbol.value(), ex.getMessage());
            return failUnavailable("invalid", symbol);
        }
    }

    private BigDecimal parsePositivePrice(String rawPrice, Symbol symbol) {
        if (rawPrice == null || rawPrice.isBlank()) {
            return failUnavailable("invalid", symbol);
        }
        try {
            BigDecimal price = new BigDecimal(rawPrice);
            if (price.compareTo(BigDecimal.ZERO) <= 0) {
                return failUnavailable("invalid", symbol);
            }
            return price;
        } catch (NumberFormatException ex) {
            log.warn("Invalid lastPrice '{}' in Redis for {}", rawPrice, symbol.value());
            return failUnavailable("invalid", symbol);
        }
    }

    private Instant parseTimestamp(Long epochMillis, Symbol symbol) {
        if (epochMillis == null || epochMillis <= 0L) {
            return failUnavailable("invalid", symbol);
        }
        return Instant.ofEpochMilli(epochMillis);
    }

    private <T> T failUnavailable(String reason, Symbol symbol) {
        return failUnavailable(
                reason, symbol, "Reference price temporarily unavailable for " + symbol.value());
    }

    private <T> T failUnavailable(String reason, Symbol symbol, String message) {
        log.warn("Reference price unavailable for {} [reason={}]", symbol.value(), reason);
        recordUnavailable(reason);
        throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, message);
    }

    private void recordUnavailable(String reason) {
        if (meterRegistry != null) {
            meterRegistry.counter(UNAVAILABLE_COUNTER_NAME, TAG_REASON, reason).increment();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TickerSnapshotPayload(String lastPrice, Long timestamp) {}
}
