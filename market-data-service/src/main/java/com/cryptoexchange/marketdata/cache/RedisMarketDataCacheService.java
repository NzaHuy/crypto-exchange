package com.cryptoexchange.marketdata.cache;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.dto.RedisCandleCacheDto;
import com.cryptoexchange.marketdata.cache.dto.RedisOrderBookCacheDto;
import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Write-through Redis cache layer for real-time market data snapshots.
 *
 * <p>Caches:
 *
 * <ul>
 *   <li>{@code ticker:{symbol}} (24h rolling stats)
 *   <li>{@code candle:{symbol}:1m:live} (currently forming 1-minute candlestick)
 *   <li>{@code depth:{symbol}} (L2 order book snapshot)
 * </ul>
 *
 * <p>Employs a fail-open resilience strategy: Redis write failures increment metrics and emit
 * warning logs without bubbling up to disrupt the WebSocket stream pipeline. All keys have no TTL
 * and are overwritten on each update.
 */
@Service
public class RedisMarketDataCacheService implements MarketDataStreamListener {

    private static final Logger log = LoggerFactory.getLogger(RedisMarketDataCacheService.class);

    private static final String TICKER_KEY_PREFIX = "ticker:";
    private static final String CANDLE_KEY_PREFIX = "candle:";
    private static final String DEPTH_KEY_PREFIX = "depth:";

    private static final String DEPTH_ATOMIC_WRITE_LUA =
            """
            local current_seq = redis.call('GET', KEYS[2])
            if not current_seq or tonumber(ARGV[2]) > tonumber(current_seq) then
                redis.call('SET', KEYS[1], ARGV[1])
                redis.call('SET', KEYS[2], ARGV[2])
                return 1
            else
                return 0
            end
            """;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Counter redisErrorCounter;
    private final RedisScript<Long> depthAtomicWriteScript;

    public RedisMarketDataCacheService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Optional<MeterRegistry> meterRegistry) {
        this.redisTemplate =
                Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(DEPTH_ATOMIC_WRITE_LUA);
        script.setResultType(Long.class);
        this.depthAtomicWriteScript = script;
        this.redisErrorCounter =
                Objects.requireNonNull(meterRegistry, "meterRegistry must not be null")
                        .map(
                                registry ->
                                        Counter.builder("marketdata.redis.errors")
                                                .description(
                                                        "Count of failed Redis market data cache operations")
                                                .register(registry))
                        .orElse(null);
    }

    @Override
    public void onTrade(ReferenceTrade trade) {
        // Trade ingestion is persisted to TimescaleDB and broadcast via Kafka; no Redis cache
        // needed.
    }

    @Override
    public void onTicker(ReferenceTicker ticker) {
        Objects.requireNonNull(ticker, "ticker must not be null");
        writeSnapshot(
                "ticker", buildTickerKey(ticker.symbol()), RedisTickerCacheDto.fromDomain(ticker));
    }

    @Override
    public void onCandle(ReferenceCandle candle) {
        Objects.requireNonNull(candle, "candle must not be null");
        if (candle.interval() != CandleInterval.ONE_MINUTE || candle.isClosed()) {
            log.trace(
                    "Skipping Redis live cache update for non-1m or closed candle: interval={}, isClosed={}",
                    candle.interval(),
                    candle.isClosed());
            return;
        }

        writeSnapshot(
                "candle",
                buildLiveCandleKey(candle.symbol(), candle.interval()),
                RedisCandleCacheDto.fromDomain(candle));
    }

    @Override
    public void onOrderBook(ReferenceOrderBook orderBook) {
        Objects.requireNonNull(orderBook, "orderBook must not be null");
        writeDepthSnapshot(
                orderBook.symbol(),
                orderBook.lastUpdateId(),
                RedisOrderBookCacheDto.fromDomain(orderBook));
    }

    private void writeDepthSnapshot(Symbol symbol, long updateId, RedisOrderBookCacheDto dto) {
        String key = buildDepthKey(symbol);
        String seqKey = buildDepthSeqKey(symbol);
        try {
            String json = objectMapper.writeValueAsString(dto);
            Long result =
                    redisTemplate.execute(
                            depthAtomicWriteScript,
                            List.of(key, seqKey),
                            json,
                            String.valueOf(updateId));
            if (result != null && result == 1L) {
                log.trace(
                        "Updated Redis depth cache for key '{}' with lastUpdateId {}",
                        key,
                        updateId);
            } else {
                log.warn(
                        "Redis rejected out-of-order depth snapshot for {}: incoming updateId={} <= existing sequence",
                        symbol,
                        updateId);
            }
        } catch (JsonProcessingException | RuntimeException e) {
            handleError("depth", key, e);
        }
    }

    private void writeSnapshot(String operation, String key, Object dto) {
        try {
            String json = objectMapper.writeValueAsString(dto);
            redisTemplate.opsForValue().set(key, json);
            log.trace("Updated Redis {} cache for key '{}'", operation, key);
        } catch (JsonProcessingException | RuntimeException e) {
            handleError(operation, key, e);
        }
    }

    /** Reads the raw JSON snapshot for a ticker from Redis. */
    public Optional<String> getRawTicker(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        return getRaw(buildTickerKey(symbol));
    }

    /** Reads and deserializes the ticker snapshot for a symbol from Redis. */
    public Optional<RedisTickerCacheDto> getTicker(Symbol symbol) {
        return getRawTicker(symbol).flatMap(json -> deserialize(json, RedisTickerCacheDto.class));
    }

    /**
     * Reads and deserializes ticker snapshots for multiple symbols in a single MGET network
     * round-trip.
     *
     * <p>Filters out missing or uncached keys gracefully, returning only available snapshots.
     *
     * @param symbols list of canonical symbols to query
     * @return list of present RedisTickerCacheDto snapshots
     */
    public List<RedisTickerCacheDto> getTickers(List<Symbol> symbols) {
        if (symbols == null || symbols.isEmpty()) {
            return List.of();
        }
        List<String> keys =
                symbols.stream()
                        .filter(Objects::nonNull)
                        .map(RedisMarketDataCacheService::buildTickerKey)
                        .toList();
        if (keys.isEmpty()) {
            return List.of();
        }

        List<String> rawJsons;
        try {
            rawJsons = redisTemplate.opsForValue().multiGet(keys);
        } catch (RuntimeException e) {
            handleError("getTickers", keys, e);
            throw e;
        }

        if (rawJsons == null || rawJsons.isEmpty()) {
            return List.of();
        }

        return rawJsons.stream()
                .filter(Objects::nonNull)
                .map(json -> deserialize(json, RedisTickerCacheDto.class))
                .flatMap(Optional::stream)
                .toList();
    }

    /** Reads the raw JSON snapshot for a live forming candle from Redis. */
    public Optional<String> getRawLiveCandle(Symbol symbol, CandleInterval interval) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(interval, "interval must not be null");
        return getRaw(buildLiveCandleKey(symbol, interval));
    }

    /** Reads and deserializes the live candle snapshot from Redis. */
    public Optional<RedisCandleCacheDto> getLiveCandle(Symbol symbol, CandleInterval interval) {
        return getRawLiveCandle(symbol, interval)
                .flatMap(json -> deserialize(json, RedisCandleCacheDto.class));
    }

    /** Reads the raw JSON snapshot for an L2 order book from Redis. */
    public Optional<String> getRawDepth(Symbol symbol) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        return getRaw(buildDepthKey(symbol));
    }

    /** Reads and deserializes the order book snapshot from Redis. */
    public Optional<RedisOrderBookCacheDto> getDepth(Symbol symbol) {
        return getRawDepth(symbol).flatMap(json -> deserialize(json, RedisOrderBookCacheDto.class));
    }

    public static String buildTickerKey(Symbol symbol) {
        return TICKER_KEY_PREFIX + symbol.value();
    }

    public static String buildLiveCandleKey(Symbol symbol, CandleInterval interval) {
        return CANDLE_KEY_PREFIX + symbol.value() + ":" + interval.getCode() + ":live";
    }

    public static String buildDepthKey(Symbol symbol) {
        return DEPTH_KEY_PREFIX + symbol.value();
    }

    public static String buildDepthSeqKey(Symbol symbol) {
        return DEPTH_KEY_PREFIX + symbol.value() + ":seq";
    }

    private Optional<String> getRaw(String key) {
        try {
            return Optional.ofNullable(redisTemplate.opsForValue().get(key));
        } catch (RuntimeException e) {
            handleError("getRaw", key, e);
            throw e;
        }
    }

    private <T> Optional<T> deserialize(String json, Class<T> targetClass) {
        try {
            return Optional.ofNullable(objectMapper.readValue(json, targetClass));
        } catch (JsonProcessingException e) {
            log.warn(
                    "Failed to deserialize cached Redis payload into {}: {}",
                    targetClass.getSimpleName(),
                    e.getMessage());
            return Optional.empty();
        }
    }

    private void handleError(String operation, String key, Exception e) {
        log.warn(
                "Redis market data cache failure during {} for key '{}': {}",
                operation,
                key,
                e.getMessage());
        if (redisErrorCounter != null) {
            redisErrorCounter.increment();
        }
    }

    private void handleError(String operation, Collection<String> keys, Exception e) {
        log.warn(
                "Redis market data cache failure during {} for {} keys {}: {}",
                operation,
                keys.size(),
                keys,
                e.getMessage());
        if (redisErrorCounter != null) {
            redisErrorCounter.increment();
        }
    }
}
