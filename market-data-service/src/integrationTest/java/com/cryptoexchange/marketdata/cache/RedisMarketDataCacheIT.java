package com.cryptoexchange.marketdata.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.cache.dto.RedisCandleCacheDto;
import com.cryptoexchange.marketdata.cache.dto.RedisOrderBookCacheDto;
import com.cryptoexchange.marketdata.cache.dto.RedisTickerCacheDto;
import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(properties = {"marketdata.provider=disabled"})
class RedisMarketDataCacheIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> postgresContainer;
    private static GenericContainer<?> redisContainer;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        // PostgreSQL / TimescaleDB
        if (isPortReachable(5432)) {
            registry.add(
                    "spring.datasource.url",
                    () -> "jdbc:postgresql://localhost:5432/marketdata_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
        } else {
            PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(TIMESCALE_IMAGE);
            pg.withDatabaseName("marketdata_db");
            pg.withUsername("crypto_admin");
            pg.withPassword("crypto_secret");
            pg.start();
            postgresContainer = pg;
            registry.add("spring.datasource.url", pg::getJdbcUrl);
            registry.add("spring.datasource.username", pg::getUsername);
            registry.add("spring.datasource.password", pg::getPassword);
        }

        // Redis
        Integer localRedisPort = resolveLocalRedisPort();
        if (localRedisPort != null) {
            registry.add("spring.data.redis.host", () -> "localhost");
            registry.add("spring.data.redis.port", () -> localRedisPort);
            registry.add("spring.data.redis.timeout", () -> "2000ms");
        } else {
            GenericContainer<?> redis =
                    new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"));
            redis.withExposedPorts(6379);
            redis.start();
            redisContainer = redis;
            registry.add("spring.data.redis.host", redis::getHost);
            registry.add("spring.data.redis.port", redis::getFirstMappedPort);
            registry.add("spring.data.redis.timeout", () -> "2000ms");
        }
    }

    private static Integer resolveLocalRedisPort() {
        if (isPortReachable(6380)) {
            return 6380;
        }
        if (isPortReachable(6379)) {
            return 6379;
        }
        return null;
    }

    @AfterAll
    static void tearDown() {
        if (redisContainer != null) {
            redisContainer.stop();
        }
        if (postgresContainer != null) {
            postgresContainer.stop();
        }
    }

    private static boolean isPortReachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", port), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Autowired private BinanceStreamParser parser;

    @Autowired private MarketDataStreamListener streamListener;

    @Autowired private StringRedisTemplate redisTemplate;

    @Autowired private RedisMarketDataCacheService cacheService;

    private final Symbol btcUsdt = Symbol.of("BTC_USDT");

    @BeforeEach
    void cleanRedisKeys() {
        redisTemplate.delete(
                List.of(
                        "ticker:BTC_USDT",
                        "ticker:ETH_USDT",
                        "candle:BTC_USDT:1m:live",
                        "depth:BTC_USDT",
                        "depth:BTC_USDT:seq"));
    }

    @Test
    @DisplayName(
            "Simulate WS 24hrTicker frame -> verify ticker:BTC_USDT cached in Redis without TTL")
    void shouldCacheTickerFromWebSocketPayload() {
        String tickerFrame =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "p": "550.00",
                    "P": "1.92",
                    "h": "29100.00",
                    "l": "28100.00",
                    "c": "28650.00",
                    "v": "1520.50",
                    "q": "43500000.00",
                    "b": "28649.00",
                    "a": "28651.00"
                  }
                }
                """;

        boolean dispatched = parser.parseAndDispatch(tickerFrame, streamListener);
        assertThat(dispatched).isTrue();

        String key = "ticker:BTC_USDT";
        String rawJson = redisTemplate.opsForValue().get(key);
        assertThat(rawJson).isNotNull();

        Long ttl = redisTemplate.getExpire(key);
        assertThat(ttl).isEqualTo(-1L); // -1 signifies no expiration TTL set

        Optional<RedisTickerCacheDto> cachedDto = cacheService.getTicker(btcUsdt);
        assertThat(cachedDto).isPresent();
        RedisTickerCacheDto ticker = cachedDto.get();
        assertThat(ticker.symbol()).isEqualTo("BTC_USDT");
        assertThat(ticker.lastPrice()).isEqualTo("28650.00");
        assertThat(ticker.priceChange()).isEqualTo("550.00");
        assertThat(ticker.priceChangePercent()).isEqualTo("1.92");
        assertThat(ticker.highPrice()).isEqualTo("29100.00");
        assertThat(ticker.lowPrice()).isEqualTo("28100.00");
        assertThat(ticker.volume()).isEqualTo("1520.50");
        assertThat(ticker.quoteVolume()).isEqualTo("43500000.00");
        assertThat(ticker.bestBid()).isEqualTo("28649.00");
        assertThat(ticker.bestAsk()).isEqualTo("28651.00");
        assertThat(ticker.timestamp()).isEqualTo(1672515782136L);
    }

    @Test
    @DisplayName(
            "Simulate WS kline (k.x=false) frame -> verify candle:BTC_USDT:1m:live cached in Redis without TTL")
    void shouldCacheLiveFormingCandleFromWebSocketPayload() {
        String klineFrame =
                """
                {
                  "stream": "btcusdt@kline_1m",
                  "data": {
                    "e": "kline",
                    "E": 1672515782136,
                    "s": "BTCUSDT",
                    "k": {
                      "t": 1672515780000,
                      "T": 1672515839999,
                      "s": "BTCUSDT",
                      "i": "1m",
                      "o": "28500.00",
                      "c": "28620.00",
                      "h": "28650.00",
                      "l": "28480.00",
                      "v": "24.5000",
                      "x": false
                    }
                  }
                }
                """;

        boolean dispatched = parser.parseAndDispatch(klineFrame, streamListener);
        assertThat(dispatched).isTrue();

        String key = "candle:BTC_USDT:1m:live";
        String rawJson = redisTemplate.opsForValue().get(key);
        assertThat(rawJson).isNotNull();

        Long ttl = redisTemplate.getExpire(key);
        assertThat(ttl).isEqualTo(-1L);

        Optional<RedisCandleCacheDto> cachedDto =
                cacheService.getLiveCandle(btcUsdt, CandleInterval.ONE_MINUTE);
        assertThat(cachedDto).isPresent();
        RedisCandleCacheDto candle = cachedDto.get();
        assertThat(candle.symbol()).isEqualTo("BTC_USDT");
        assertThat(candle.interval()).isEqualTo("1m");
        assertThat(candle.openTime()).isEqualTo(1672515780000L);
        assertThat(candle.closeTime()).isEqualTo(1672515839999L);
        assertThat(candle.open()).isEqualTo("28500.00");
        assertThat(candle.close()).isEqualTo("28620.00");
        assertThat(candle.high()).isEqualTo("28650.00");
        assertThat(candle.low()).isEqualTo("28480.00");
        assertThat(candle.volume()).isEqualTo("24.5000");
        assertThat(candle.isClosed()).isFalse();

        // Closed candle frame (x=true) must NOT overwrite live forming candle cache
        String closedKlineFrame =
                """
                {
                  "stream": "btcusdt@kline_1m",
                  "data": {
                    "e": "kline",
                    "E": 1672515840000,
                    "s": "BTCUSDT",
                    "k": {
                      "t": 1672515780000,
                      "T": 1672515839999,
                      "s": "BTCUSDT",
                      "i": "1m",
                      "o": "28500.00",
                      "c": "28700.00",
                      "h": "28700.00",
                      "l": "28480.00",
                      "v": "25.0000",
                      "x": true
                    }
                  }
                }
                """;
        parser.parseAndDispatch(closedKlineFrame, streamListener);

        Optional<RedisCandleCacheDto> afterClosed =
                cacheService.getLiveCandle(btcUsdt, CandleInterval.ONE_MINUTE);
        assertThat(afterClosed).isPresent();
        // Price remains from forming candle (28620.00), not overwritten by closed candle (28700.00)
        assertThat(afterClosed.get().close()).isEqualTo("28620.00");
        assertThat(afterClosed.get().isClosed()).isFalse();
    }

    @Test
    @DisplayName(
            "Simulate WS depth frame -> verify depth:BTC_USDT cached with formatted pairs without TTL")
    void shouldCacheOrderBookDepthFromWebSocketPayload() {
        String depthFrame =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 99887766,
                    "bids": [
                      ["28649.00", "1.250"],
                      ["28648.50", "3.400"]
                    ],
                    "asks": [
                      ["28650.50", "0.850"],
                      ["28651.00", "2.100"]
                    ]
                  }
                }
                """;

        boolean dispatched = parser.parseAndDispatch(depthFrame, streamListener);
        assertThat(dispatched).isTrue();

        String key = "depth:BTC_USDT";
        String rawJson = redisTemplate.opsForValue().get(key);
        assertThat(rawJson).isNotNull();

        Long ttl = redisTemplate.getExpire(key);
        assertThat(ttl).isEqualTo(-1L);

        Optional<RedisOrderBookCacheDto> cachedDto = cacheService.getDepth(btcUsdt);
        assertThat(cachedDto).isPresent();
        RedisOrderBookCacheDto depth = cachedDto.get();
        assertThat(depth.symbol()).isEqualTo("BTC_USDT");
        assertThat(depth.lastUpdateId()).isEqualTo(99887766L);
        assertThat(depth.bids())
                .containsExactly(List.of("28649.00", "1.250"), List.of("28648.50", "3.400"));
        assertThat(depth.asks())
                .containsExactly(List.of("28650.50", "0.850"), List.of("28651.00", "2.100"));
    }

    @Test
    @DisplayName("Verify that subsequent WS updates overwrite previous Redis values")
    void shouldOverwriteValuesOnSubsequentUpdates() {
        String firstTicker =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1000, "s": "BTCUSDT",
                    "p": "100.00", "P": "1.00", "h": "29000.00", "l": "28000.00",
                    "c": "28100.00", "v": "100.00", "q": "2810000.00",
                    "b": "28099.00", "a": "28101.00"
                  }
                }
                """;
        parser.parseAndDispatch(firstTicker, streamListener);

        Optional<RedisTickerCacheDto> firstRead = cacheService.getTicker(btcUsdt);
        assertThat(firstRead).isPresent();
        assertThat(firstRead.get().lastPrice()).isEqualTo("28100.00");

        String secondTicker =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 2000, "s": "BTCUSDT",
                    "p": "200.00", "P": "2.00", "h": "29200.00", "l": "28000.00",
                    "c": "28200.00", "v": "150.00", "q": "4230000.00",
                    "b": "28199.00", "a": "28201.00"
                  }
                }
                """;
        parser.parseAndDispatch(secondTicker, streamListener);

        Optional<RedisTickerCacheDto> secondRead = cacheService.getTicker(btcUsdt);
        assertThat(secondRead).isPresent();
        assertThat(secondRead.get().lastPrice()).isEqualTo("28200.00");
    }

    @Test
    @DisplayName("Simulate multiple WS ticker frames -> verify getTickers returns all via multiGet")
    void shouldMultiGetTickersForMultipleSymbolsFromRedis() {
        String btcFrame =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1000, "s": "BTCUSDT",
                    "p": "500.00", "P": "1.50", "h": "30000.00", "l": "28000.00",
                    "c": "29500.00", "v": "1000.00", "q": "29500000.00",
                    "b": "29499.00", "a": "29501.00"
                  }
                }
                """;
        String ethFrame =
                """
                {
                  "stream": "ethusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1000, "s": "ETHUSDT",
                    "p": "50.00", "P": "2.50", "h": "2000.00", "l": "1900.00",
                    "c": "1950.00", "v": "5000.00", "q": "9750000.00",
                    "b": "1949.00", "a": "1951.00"
                  }
                }
                """;

        parser.parseAndDispatch(btcFrame, streamListener);
        parser.parseAndDispatch(ethFrame, streamListener);

        Symbol ethUsdt = Symbol.of("ETH_USDT");
        Symbol solUsdt = Symbol.of("SOL_USDT");

        List<RedisTickerCacheDto> results =
                cacheService.getTickers(List.of(btcUsdt, ethUsdt, solUsdt));

        assertThat(results).hasSize(2);
        assertThat(results)
                .extracting(RedisTickerCacheDto::symbol)
                .containsExactlyInAnyOrder("BTC_USDT", "ETH_USDT");
    }

    @Test
    @DisplayName(
            "Verify atomic monotonic sequence guard enforces order and creates :seq key in Redis")
    void shouldEnforceMonotonicSequenceGuardOnRealRedis() {
        String depth1 =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 100,
                    "bids": [["28000.00", "1.0"]],
                    "asks": [["28010.00", "1.0"]]
                  }
                }
                """;
        String depthOlder =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 90,
                    "bids": [["27990.00", "1.0"]],
                    "asks": [["28020.00", "1.0"]]
                  }
                }
                """;
        String depthNewer =
                """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": 110,
                    "bids": [["28005.00", "2.0"]],
                    "asks": [["28015.00", "2.0"]]
                  }
                }
                """;

        parser.parseAndDispatch(depth1, streamListener);
        assertThat(redisTemplate.opsForValue().get("depth:BTC_USDT:seq")).isEqualTo("100");
        assertThat(cacheService.getDepth(btcUsdt).orElseThrow().lastUpdateId()).isEqualTo(100L);

        // Older frame must be rejected and not overwrite Redis
        parser.parseAndDispatch(depthOlder, streamListener);
        assertThat(redisTemplate.opsForValue().get("depth:BTC_USDT:seq")).isEqualTo("100");
        assertThat(cacheService.getDepth(btcUsdt).orElseThrow().lastUpdateId()).isEqualTo(100L);

        // Newer frame must be accepted and overwrite Redis
        parser.parseAndDispatch(depthNewer, streamListener);
        assertThat(redisTemplate.opsForValue().get("depth:BTC_USDT:seq")).isEqualTo("110");
        assertThat(cacheService.getDepth(btcUsdt).orElseThrow().lastUpdateId()).isEqualTo(110L);
    }
}
