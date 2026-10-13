package com.cryptoexchange.marketdata.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.dto.RedisCandleCacheDto;
import com.cryptoexchange.marketdata.cache.dto.RedisOrderBookCacheDto;
import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.cryptoexchange.marketdata.domain.reference.PriceLevel;
import com.cryptoexchange.marketdata.domain.reference.ReferenceCandle;
import com.cryptoexchange.marketdata.domain.reference.ReferenceOrderBook;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTicker;
import com.cryptoexchange.marketdata.domain.reference.ReferenceTrade;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@ExtendWith(MockitoExtension.class)
class RedisMarketDataCacheServiceTest {

    @Mock private StringRedisTemplate redisTemplate;

    @Mock private ValueOperations<String, String> valueOperations;

    private ObjectMapper objectMapper;
    private MeterRegistry meterRegistry;
    private RedisMarketDataCacheService cacheService;

    private final Symbol btcUsdt = Symbol.of("BTC_USDT");

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        meterRegistry = new SimpleMeterRegistry();
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        cacheService =
                new RedisMarketDataCacheService(
                        redisTemplate, objectMapper, Optional.of(meterRegistry));
    }

    @SuppressWarnings("unchecked")
    private static RedisScript<Long> anyRedisScript() {
        return any(RedisScript.class);
    }

    @Test
    void shouldCacheTickerWithoutTtl() throws Exception {
        Instant now = Instant.ofEpochMilli(1672515782000L);
        ReferenceTicker ticker =
                new ReferenceTicker(
                        btcUsdt,
                        new BigDecimal("28500.50"),
                        new BigDecimal("500.25"),
                        new BigDecimal("1.78"),
                        new BigDecimal("29000.00"),
                        new BigDecimal("28000.00"),
                        new BigDecimal("1500.1234"),
                        new BigDecimal("42750000.5678"),
                        new BigDecimal("28500.00"),
                        new BigDecimal("28501.00"),
                        now);

        cacheService.onTicker(ticker);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).set(eq("ticker:BTC_USDT"), jsonCaptor.capture());

        RedisTickerCacheDto cached =
                objectMapper.readValue(jsonCaptor.getValue(), RedisTickerCacheDto.class);
        assertThat(cached.symbol()).isEqualTo("BTC_USDT");
        assertThat(cached.lastPrice()).isEqualTo("28500.50");
        assertThat(cached.priceChange()).isEqualTo("500.25");
        assertThat(cached.priceChangePercent()).isEqualTo("1.78");
        assertThat(cached.highPrice()).isEqualTo("29000.00");
        assertThat(cached.lowPrice()).isEqualTo("28000.00");
        assertThat(cached.volume()).isEqualTo("1500.1234");
        assertThat(cached.quoteVolume()).isEqualTo("42750000.5678");
        assertThat(cached.bestBid()).isEqualTo("28500.00");
        assertThat(cached.bestAsk()).isEqualTo("28501.00");
        assertThat(cached.timestamp()).isEqualTo(1672515782000L);
    }

    @Test
    void shouldCache1mCandleWithoutTtl() throws Exception {
        Instant open = Instant.ofEpochMilli(1672515780000L);
        Instant close = Instant.ofEpochMilli(1672515839999L);
        ReferenceCandle candle =
                new ReferenceCandle(
                        btcUsdt,
                        CandleInterval.ONE_MINUTE,
                        open,
                        close,
                        new BigDecimal("28400.00"),
                        new BigDecimal("28600.00"),
                        new BigDecimal("28350.00"),
                        new BigDecimal("28550.00"),
                        new BigDecimal("12.3456"),
                        false);

        cacheService.onCandle(candle);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).set(eq("candle:BTC_USDT:1m:live"), jsonCaptor.capture());

        RedisCandleCacheDto cached =
                objectMapper.readValue(jsonCaptor.getValue(), RedisCandleCacheDto.class);
        assertThat(cached.symbol()).isEqualTo("BTC_USDT");
        assertThat(cached.interval()).isEqualTo("1m");
        assertThat(cached.openTime()).isEqualTo(1672515780000L);
        assertThat(cached.closeTime()).isEqualTo(1672515839999L);
        assertThat(cached.open()).isEqualTo("28400.00");
        assertThat(cached.high()).isEqualTo("28600.00");
        assertThat(cached.low()).isEqualTo("28350.00");
        assertThat(cached.close()).isEqualTo("28550.00");
        assertThat(cached.volume()).isEqualTo("12.3456");
        assertThat(cached.isClosed()).isFalse();
    }

    @Test
    void shouldSkipNon1mCandleUpdates() {
        ReferenceCandle fiveMinCandle =
                new ReferenceCandle(
                        btcUsdt,
                        CandleInterval.FIVE_MINUTES,
                        Instant.now(),
                        Instant.now().plusSeconds(300),
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        false);

        cacheService.onCandle(fiveMinCandle);

        verify(valueOperations, never()).set(anyString(), anyString());
    }

    @Test
    void shouldSkipClosed1mCandleUpdates() {
        ReferenceCandle closedCandle =
                new ReferenceCandle(
                        btcUsdt,
                        CandleInterval.ONE_MINUTE,
                        Instant.now(),
                        Instant.now().plusSeconds(60),
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        true);

        cacheService.onCandle(closedCandle);

        verify(valueOperations, never()).set(anyString(), anyString());
    }

    @Test
    void shouldCacheDepthWithFormattedPairsWithoutTtl() throws Exception {
        Instant timestamp = Instant.ofEpochMilli(1672515782100L);
        ReferenceOrderBook orderBook =
                new ReferenceOrderBook(
                        btcUsdt,
                        12345678L,
                        List.of(
                                new PriceLevel(new BigDecimal("28500.00"), new BigDecimal("1.5")),
                                new PriceLevel(new BigDecimal("28490.00"), new BigDecimal("2.3"))),
                        List.of(
                                new PriceLevel(new BigDecimal("28510.00"), new BigDecimal("0.8")),
                                new PriceLevel(new BigDecimal("28520.00"), new BigDecimal("1.2"))),
                        timestamp);

        when(redisTemplate.execute(
                        anyRedisScript(),
                        eq(List.of("depth:BTC_USDT", "depth:BTC_USDT:seq")),
                        anyString(),
                        eq("12345678")))
                .thenReturn(1L);

        cacheService.onOrderBook(orderBook);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate)
                .execute(
                        anyRedisScript(),
                        eq(List.of("depth:BTC_USDT", "depth:BTC_USDT:seq")),
                        jsonCaptor.capture(),
                        eq("12345678"));

        RedisOrderBookCacheDto cached =
                objectMapper.readValue(jsonCaptor.getValue(), RedisOrderBookCacheDto.class);
        assertThat(cached.symbol()).isEqualTo("BTC_USDT");
        assertThat(cached.lastUpdateId()).isEqualTo(12345678L);
        assertThat(cached.timestamp()).isEqualTo(1672515782100L);
        assertThat(cached.bids())
                .containsExactly(List.of("28500.00", "1.5"), List.of("28490.00", "2.3"));
        assertThat(cached.asks())
                .containsExactly(List.of("28510.00", "0.8"), List.of("28520.00", "1.2"));
    }

    @Test
    void shouldIgnoreTrades() {
        ReferenceTrade trade =
                new ReferenceTrade(
                        btcUsdt,
                        BigDecimal.valueOf(28500),
                        BigDecimal.ONE,
                        Instant.now(),
                        OrderSide.BUY,
                        "123");

        cacheService.onTrade(trade);

        verify(valueOperations, never()).set(anyString(), anyString());
    }

    @Test
    void shouldFailOpenAndIncrementMetricOnRedisWriteError() {
        doThrow(new QueryTimeoutException("Redis connection timed out"))
                .when(valueOperations)
                .set(anyString(), anyString());

        ReferenceTicker ticker =
                new ReferenceTicker(
                        btcUsdt,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        Instant.now());

        assertThatCode(() -> cacheService.onTicker(ticker)).doesNotThrowAnyException();

        double errorCount = meterRegistry.get("marketdata.redis.errors").counter().count();
        assertThat(errorCount).isEqualTo(1.0);
    }

    @Test
    void shouldReadAndDeserializeSnapshotsCorrectly() throws Exception {
        String tickerJson =
                """
                {
                  "symbol": "BTC_USDT",
                  "lastPrice": "28500.00",
                  "priceChange": "500.00",
                  "priceChangePercent": "1.75",
                  "highPrice": "29000.00",
                  "lowPrice": "28000.00",
                  "volume": "1500.00",
                  "quoteVolume": "42750000.00",
                  "bestBid": "28499.50",
                  "bestAsk": "28500.50",
                  "timestamp": 1672515782000
                }
                """;
        when(valueOperations.get("ticker:BTC_USDT")).thenReturn(tickerJson);

        Optional<RedisTickerCacheDto> ticker = cacheService.getTicker(btcUsdt);
        assertThat(ticker).isPresent();
        assertThat(ticker.get().lastPrice()).isEqualTo("28500.00");
        assertThat(ticker.get().bestBid()).isEqualTo("28499.50");

        when(valueOperations.get("depth:BTC_USDT")).thenReturn(null);
        Optional<RedisOrderBookCacheDto> missingDepth = cacheService.getDepth(btcUsdt);
        assertThat(missingDepth).isEmpty();
    }

    @Test
    void shouldMultiGetAndDeserializeTickersCorrectly() {
        Symbol ethUsdt = Symbol.of("ETH_USDT");
        String btcJson =
                """
                {
                  "symbol": "BTC_USDT",
                  "lastPrice": "28500.00",
                  "priceChange": "500.00",
                  "priceChangePercent": "1.75",
                  "highPrice": "29000.00",
                  "lowPrice": "28000.00",
                  "volume": "1500.00",
                  "quoteVolume": "42750000.00",
                  "bestBid": "28499.50",
                  "bestAsk": "28500.50",
                  "timestamp": 1672515782000
                }
                """;
        String ethJson =
                """
                {
                  "symbol": "ETH_USDT",
                  "lastPrice": "1850.00",
                  "priceChange": "50.00",
                  "priceChangePercent": "2.75",
                  "highPrice": "1900.00",
                  "lowPrice": "1800.00",
                  "volume": "10000.00",
                  "quoteVolume": "18500000.00",
                  "bestBid": "1849.50",
                  "bestAsk": "1850.50",
                  "timestamp": 1672515782000
                }
                """;

        List<String> keys = List.of("ticker:BTC_USDT", "ticker:ETH_USDT");
        when(valueOperations.multiGet(keys)).thenReturn(List.of(btcJson, ethJson));

        List<RedisTickerCacheDto> tickers = cacheService.getTickers(List.of(btcUsdt, ethUsdt));

        assertThat(tickers).hasSize(2);
        assertThat(tickers.get(0).symbol()).isEqualTo("BTC_USDT");
        assertThat(tickers.get(0).lastPrice()).isEqualTo("28500.00");
        assertThat(tickers.get(1).symbol()).isEqualTo("ETH_USDT");
        assertThat(tickers.get(1).lastPrice()).isEqualTo("1850.00");
    }

    @Test
    void shouldHandlePartialCacheMissInGetTickers() {
        Symbol ethUsdt = Symbol.of("ETH_USDT");
        String btcJson =
                """
                {
                  "symbol": "BTC_USDT",
                  "lastPrice": "28500.00",
                  "priceChange": "500.00",
                  "priceChangePercent": "1.75",
                  "highPrice": "29000.00",
                  "lowPrice": "28000.00",
                  "volume": "1500.00",
                  "quoteVolume": "42750000.00",
                  "bestBid": "28499.50",
                  "bestAsk": "28500.50",
                  "timestamp": 1672515782000
                }
                """;

        List<String> keys = List.of("ticker:BTC_USDT", "ticker:ETH_USDT");
        List<String> valuesWithNull = new ArrayList<>();
        valuesWithNull.add(btcJson);
        valuesWithNull.add(null);
        when(valueOperations.multiGet(keys)).thenReturn(valuesWithNull);

        List<RedisTickerCacheDto> tickers = cacheService.getTickers(List.of(btcUsdt, ethUsdt));

        assertThat(tickers).hasSize(1);
        assertThat(tickers.get(0).symbol()).isEqualTo("BTC_USDT");
    }

    @Test
    void shouldReturnEmptyListWhenSymbolsEmptyOrAllMiss() {
        assertThat(cacheService.getTickers(null)).isEmpty();
        assertThat(cacheService.getTickers(List.of())).isEmpty();
        verify(valueOperations, never()).multiGet(anyList());

        Symbol ethUsdt = Symbol.of("ETH_USDT");
        List<String> keys = List.of("ticker:BTC_USDT", "ticker:ETH_USDT");
        List<String> allNulls = new ArrayList<>();
        allNulls.add(null);
        allNulls.add(null);
        when(valueOperations.multiGet(keys)).thenReturn(allNulls);

        assertThat(cacheService.getTickers(List.of(btcUsdt, ethUsdt))).isEmpty();
    }

    @Test
    void shouldPropagateExceptionWhenMultiGetFails() {
        Symbol ethUsdt = Symbol.of("ETH_USDT");
        List<String> keys = List.of("ticker:BTC_USDT", "ticker:ETH_USDT");
        doThrow(new QueryTimeoutException("Redis multiGet timeout"))
                .when(valueOperations)
                .multiGet(keys);

        assertThrows(
                QueryTimeoutException.class,
                () -> cacheService.getTickers(List.of(btcUsdt, ethUsdt)));

        double errorCount = meterRegistry.get("marketdata.redis.errors").counter().count();
        assertThat(errorCount).isEqualTo(1.0);
    }

    @Test
    void shouldDropOutOfOrderDepthSnapshots() {
        ReferenceOrderBook newer =
                new ReferenceOrderBook(
                        btcUsdt,
                        200L,
                        List.of(new PriceLevel(new BigDecimal("28500.00"), BigDecimal.ONE)),
                        List.of(new PriceLevel(new BigDecimal("28510.00"), BigDecimal.ONE)),
                        Instant.now());

        ReferenceOrderBook older =
                new ReferenceOrderBook(
                        btcUsdt,
                        150L,
                        List.of(new PriceLevel(new BigDecimal("28490.00"), BigDecimal.ONE)),
                        List.of(new PriceLevel(new BigDecimal("28520.00"), BigDecimal.ONE)),
                        Instant.now());

        ReferenceOrderBook evenNewer =
                new ReferenceOrderBook(
                        btcUsdt,
                        250L,
                        List.of(new PriceLevel(new BigDecimal("28505.00"), BigDecimal.ONE)),
                        List.of(new PriceLevel(new BigDecimal("28515.00"), BigDecimal.ONE)),
                        Instant.now());

        // First update accepted by Redis Lua
        when(redisTemplate.execute(
                        anyRedisScript(),
                        eq(List.of("depth:BTC_USDT", "depth:BTC_USDT:seq")),
                        anyString(),
                        eq("200")))
                .thenReturn(1L);

        // Older out-of-order update rejected by Redis Lua
        when(redisTemplate.execute(
                        anyRedisScript(),
                        eq(List.of("depth:BTC_USDT", "depth:BTC_USDT:seq")),
                        anyString(),
                        eq("150")))
                .thenReturn(0L);

        // Even newer update accepted by Redis Lua
        when(redisTemplate.execute(
                        anyRedisScript(),
                        eq(List.of("depth:BTC_USDT", "depth:BTC_USDT:seq")),
                        anyString(),
                        eq("250")))
                .thenReturn(1L);

        cacheService.onOrderBook(newer);
        verify(redisTemplate, times(1))
                .execute(anyRedisScript(), anyList(), anyString(), eq("200"));

        cacheService.onOrderBook(older);
        verify(redisTemplate, times(1))
                .execute(anyRedisScript(), anyList(), anyString(), eq("150"));

        cacheService.onOrderBook(evenNewer);
        verify(redisTemplate, times(1))
                .execute(anyRedisScript(), anyList(), anyString(), eq("250"));
    }

    @Test
    void shouldHandleRedisLuaRejectingOutOfOrderDepthGracefully() {
        ReferenceOrderBook book =
                new ReferenceOrderBook(
                        btcUsdt,
                        300L,
                        List.of(new PriceLevel(new BigDecimal("28500.00"), BigDecimal.ONE)),
                        List.of(new PriceLevel(new BigDecimal("28510.00"), BigDecimal.ONE)),
                        Instant.now());

        // Redis Lua returns 0 (e.g. another instance already wrote a higher sequence)
        when(redisTemplate.execute(anyRedisScript(), anyList(), anyString(), anyString()))
                .thenReturn(0L);

        assertThatCode(() -> cacheService.onOrderBook(book)).doesNotThrowAnyException();
    }

    @Test
    void shouldFailOpenWhenRedisThrowsExceptionOnDepthWrite() {
        ReferenceOrderBook book =
                new ReferenceOrderBook(
                        btcUsdt,
                        400L,
                        List.of(new PriceLevel(new BigDecimal("28500.00"), BigDecimal.ONE)),
                        List.of(new PriceLevel(new BigDecimal("28510.00"), BigDecimal.ONE)),
                        Instant.now());

        doThrow(new QueryTimeoutException("Redis connection timed out"))
                .when(redisTemplate)
                .execute(anyRedisScript(), anyList(), anyString(), anyString());

        assertThatCode(() -> cacheService.onOrderBook(book)).doesNotThrowAnyException();

        double errorCount = meterRegistry.get("marketdata.redis.errors").counter().count();
        assertThat(errorCount).isEqualTo(1.0);
    }

    @Test
    void shouldEnforceDeepImmutabilityAndPairIntegrityOnOrderBookDto() {
        List<List<String>> mutableBids = new ArrayList<>();
        List<String> mutablePair = new ArrayList<>(List.of("28500.00", "1.5"));
        mutableBids.add(mutablePair);

        RedisOrderBookCacheDto dto =
                new RedisOrderBookCacheDto("BTC_USDT", 100L, mutableBids, List.of(), 1000L);

        // Mutating original inner list must not affect DTO
        mutablePair.set(0, "99999.00");
        assertThat(dto.bids().get(0).get(0)).isEqualTo("28500.00");

        // Inner list from DTO must be unmodifiable
        assertThrows(UnsupportedOperationException.class, () -> dto.bids().get(0).add("extra"));

        // Invalid pair size must throw
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new RedisOrderBookCacheDto(
                                "BTC_USDT", 100L, List.of(List.of("28500.00")), List.of(), 1000L));
    }
}
