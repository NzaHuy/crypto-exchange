package com.cryptoexchange.marketdata.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.marketdata.client.binance.parser.BinanceStreamParser;
import com.cryptoexchange.marketdata.port.MarketDataStreamListener;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end integration test for public Market Data REST ticker endpoints.
 *
 * <p>Validates full lifecycle: seeding real Redis cache via simulated Binance WebSocket frames,
 * dispatching HTTP requests to {@code /ticker} and {@code /ticker/{symbol}}, and verifying
 * standardized ApiResponse envelopes and numeric precision formatting per Issue #40.
 */
@SpringBootTest(properties = {"marketdata.provider=disabled"})
@AutoConfigureMockMvc
class TickerEndpointIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> postgresContainer;
    private static GenericContainer<?> redisContainer;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (isPortReachable(5432)) {
            registry.add(
                    "spring.datasource.url",
                    () -> "jdbc:postgresql://localhost:5432/marketdata_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
            registry.add("spring.datasource.hikari.maximum-pool-size", () -> "3");
            registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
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
            registry.add("spring.datasource.hikari.maximum-pool-size", () -> "3");
            registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        }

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

    private static boolean isPortReachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", port), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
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

    @Autowired private MockMvc mockMvc;

    @Autowired private BinanceStreamParser parser;

    @Autowired private MarketDataStreamListener streamListener;

    @Autowired private StringRedisTemplate redisTemplate;

    @BeforeEach
    void cleanRedisKeys() {
        redisTemplate.delete(
                List.of(
                        "ticker:BTC_USDT",
                        "ticker:ETH_USDT",
                        "candle:BTC_USDT:1m:live",
                        "depth:BTC_USDT"));
    }

    @Test
    @DisplayName(
            "GET /ticker returns empty array in ApiResponse envelope when cache is unpopulated")
    void getAllTickers_emptyCache_returns200WithEmptyDataArray() throws Exception {
        mockMvc.perform(get("/ticker").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName(
            "Seed WebSocket ticker frames -> GET /ticker returns all tickers with string decimal precision")
    void getAllTickers_seededCache_returnsAllTickersSuccessfully() throws Exception {
        String btcFrame =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1672515782000, "s": "BTCUSDT",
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
                    "e": "24hrTicker", "E": 1672515782000, "s": "ETHUSDT",
                    "p": "50.00", "P": "2.50", "h": "2000.00", "l": "1900.00",
                    "c": "1950.00", "v": "5000.00", "q": "9750000.00",
                    "b": "1949.00", "a": "1951.00"
                  }
                }
                """;

        parser.parseAndDispatch(btcFrame, streamListener);
        parser.parseAndDispatch(ethFrame, streamListener);

        mockMvc.perform(get("/ticker").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(
                        jsonPath("$.data[?(@.symbol == 'BTC_USDT')].lastPrice").value("29500.00"))
                .andExpect(
                        jsonPath("$.data[?(@.symbol == 'BTC_USDT')].highPrice").value("30000.00"))
                .andExpect(jsonPath("$.data[?(@.symbol == 'ETH_USDT')].lastPrice").value("1950.00"))
                .andExpect(jsonPath("$.data[?(@.symbol == 'ETH_USDT')].volume").value("5000.00"));
    }

    @Test
    @DisplayName("Partial cache hit -> GET /ticker returns only populated tickers gracefully")
    void getAllTickers_partialCacheHit_returnsAvailableTickers() throws Exception {
        String btcFrame =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1672515782000, "s": "BTCUSDT",
                    "p": "500.00", "P": "1.50", "h": "30000.00", "l": "28000.00",
                    "c": "29500.00", "v": "1000.00", "q": "29500000.00",
                    "b": "29499.00", "a": "29501.00"
                  }
                }
                """;
        parser.parseAndDispatch(btcFrame, streamListener);

        mockMvc.perform(get("/ticker").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].lastPrice").value("29500.00"));
    }

    @Test
    @DisplayName(
            "Corrupted ticker in cache -> GET /ticker drops corrupt entry and serves healthy ones")
    void getAllTickers_corruptedEntryInRedis_dropsCorruptAndReturnsHealthy() throws Exception {
        String btcFrame =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1672515782000, "s": "BTCUSDT",
                    "p": "500.00", "P": "1.50", "h": "30000.00", "l": "28000.00",
                    "c": "29500.00", "v": "1000.00", "q": "29500000.00",
                    "b": "29499.00", "a": "29501.00"
                  }
                }
                """;
        parser.parseAndDispatch(btcFrame, streamListener);

        // Manually poison ETH_USDT cache with invalid numeric strings
        String poisonedEthJson =
                """
                {
                  "symbol": "ETH_USDT",
                  "lastPrice": "not_a_valid_decimal",
                  "priceChange": "50.00",
                  "priceChangePercent": "2.50",
                  "highPrice": "2000.00",
                  "lowPrice": "1900.00",
                  "volume": "5000.00",
                  "quoteVolume": "9750000.00",
                  "bestBid": "1949.00",
                  "bestAsk": "1951.00",
                  "timestamp": 1672515782000
                }
                """;
        redisTemplate.opsForValue().set("ticker:ETH_USDT", poisonedEthJson);

        mockMvc.perform(get("/ticker").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].lastPrice").value("29500.00"));
    }

    @Test
    @DisplayName("GET /ticker/{symbol} returns 200 OK and normalizes casing/hyphens")
    void getTickerBySymbol_cachedSymbol_returns200WithNormalizedInput() throws Exception {
        String btcFrame =
                """
                {
                  "stream": "btcusdt@ticker",
                  "data": {
                    "e": "24hrTicker", "E": 1672515782000, "s": "BTCUSDT",
                    "p": "500.00", "P": "1.50", "h": "30000.00", "l": "28000.00",
                    "c": "29500.00", "v": "1000.00", "q": "29500000.00",
                    "b": "29499.00", "a": "29501.00"
                  }
                }
                """;
        parser.parseAndDispatch(btcFrame, streamListener);

        mockMvc.perform(get("/ticker/btc-usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.lastPrice").value("29500.00"))
                .andExpect(jsonPath("$.data.priceChange").value("500.00"))
                .andExpect(jsonPath("$.data.highPrice").value("30000.00"));
    }

    @Test
    @DisplayName(
            "GET /ticker/{symbol} returns 404 with TRADING_PAIR_NOT_FOUND when symbol is unsupported")
    void getTickerBySymbol_unsupportedSymbol_returns404() throws Exception {
        mockMvc.perform(get("/ticker/SOL_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'SOL_USDT' is not supported"));
    }

    @Test
    @DisplayName(
            "GET /ticker/{symbol} returns 503 with SERVICE_UNAVAILABLE when ticker is not yet cached")
    void getTickerBySymbol_supportedButNotCached_returns503() throws Exception {
        mockMvc.perform(get("/ticker/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Market data ticker is initializing for symbol 'BTC_USDT'"));
    }
}
