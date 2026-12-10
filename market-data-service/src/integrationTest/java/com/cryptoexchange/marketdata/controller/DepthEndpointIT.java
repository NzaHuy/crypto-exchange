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
 * End-to-end integration test for the public Market Data REST order book depth endpoint.
 *
 * <p>Validates full lifecycle: seeding real Redis cache via simulated Binance WebSocket depth
 * frames, dispatching HTTP requests to {@code /depth/{symbol}}, and verifying standardized
 * ApiResponse envelopes, limit slicing, symbol normalization, and error handling per Issue #151.
 */
@SpringBootTest(properties = {"marketdata.provider=disabled"})
@AutoConfigureMockMvc
class DepthEndpointIT {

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
                        "depth:BTC_USDT",
                        "depth:BTC_USDT:seq",
                        "depth:ETH_USDT",
                        "depth:ETH_USDT:seq"));
    }

    @Test
    @DisplayName(
            "Seed Redis depth snapshot via Binance WS frame -> GET /depth/{symbol}?limit=20 returns {bids, asks, lastUpdateId}")
    void getDepth_seededSnapshot_returnsExpectedDepthFormat() throws Exception {
        parser.parseAndDispatch(depthFrame(987654321L), streamListener);

        mockMvc.perform(get("/depth/BTC_USDT?limit=20").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastUpdateId").value(987654321))
                .andExpect(jsonPath("$.data.bids.length()").value(3))
                .andExpect(jsonPath("$.data.bids[0][0]").value("65000.00"))
                .andExpect(jsonPath("$.data.bids[0][1]").value("1.50000"))
                .andExpect(jsonPath("$.data.bids[2][0]").value("64999.00"))
                .andExpect(jsonPath("$.data.asks.length()").value(3))
                .andExpect(jsonPath("$.data.asks[0][0]").value("65000.50"))
                .andExpect(jsonPath("$.data.asks[0][1]").value("0.75000"))
                .andExpect(jsonPath("$.data.asks[2][0]").value("65001.50"))
                .andExpect(jsonPath("$.data.symbol").doesNotExist())
                .andExpect(jsonPath("$.data.timestamp").doesNotExist());
    }

    @Test
    @DisplayName(
            "GET /depth/{symbol}?limit=2 slices cached snapshot and normalizes lowercase/hyphenated symbol")
    void getDepth_customLimitAndNormalizedSymbol_slicesSnapshot() throws Exception {
        parser.parseAndDispatch(depthFrame(1001L), streamListener);

        mockMvc.perform(get("/depth/btc-usdt?limit=2").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lastUpdateId").value(1001))
                .andExpect(jsonPath("$.data.bids.length()").value(2))
                .andExpect(jsonPath("$.data.bids[0][0]").value("65000.00"))
                .andExpect(jsonPath("$.data.bids[1][0]").value("64999.50"))
                .andExpect(jsonPath("$.data.asks.length()").value(2))
                .andExpect(jsonPath("$.data.asks[0][0]").value("65000.50"))
                .andExpect(jsonPath("$.data.asks[1][0]").value("65001.00"));
    }

    private static String depthFrame(long lastUpdateId) {
        return """
                {
                  "stream": "btcusdt@depth20@100ms",
                  "data": {
                    "lastUpdateId": __LAST_UPDATE_ID__,
                    "bids": [
                      ["65000.00", "1.50000"],
                      ["64999.50", "2.25000"],
                      ["64999.00", "0.80000"]
                    ],
                    "asks": [
                      ["65000.50", "0.75000"],
                      ["65001.00", "3.10000"],
                      ["65001.50", "1.20000"]
                    ]
                  }
                }
                """
                .replace("__LAST_UPDATE_ID__", String.valueOf(lastUpdateId));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 503 when depth snapshot is not yet cached in Redis")
    void getDepth_cacheMiss_returns503() throws Exception {
        mockMvc.perform(get("/depth/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(
                        jsonPath("$.message")
                                .value("Market data depth is initializing for symbol 'BTC_USDT'"));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 404 when symbol is unsupported")
    void getDepth_unsupportedSymbol_returns404() throws Exception {
        mockMvc.perform(get("/depth/SOL_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'SOL_USDT' is not supported"));
    }

    @Test
    @DisplayName("GET /depth/{symbol} returns 400 when limit is outside [1, 20]")
    void getDepth_invalidLimit_returns400() throws Exception {
        mockMvc.perform(get("/depth/BTC_USDT?limit=25").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Query parameter 'limit' must be between 1 and 20 (received 25)"));
    }
}
