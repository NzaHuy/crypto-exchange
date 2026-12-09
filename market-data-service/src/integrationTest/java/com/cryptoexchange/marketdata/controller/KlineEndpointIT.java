package com.cryptoexchange.marketdata.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.repository.TradeRepository;
import com.cryptoexchange.marketdata.seeder.model.SyntheticTrade;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end integration test for public Market Data REST candlestick OHLCV endpoint ({@code GET
 * /klines/{symbol}}).
 *
 * <p>Validates TimescaleDB continuous aggregates across intervals, chronological ASC ordering,
 * bidirectional {@code startTime}/{@code endTime}/{@code limit} windowing, real-time aggregation,
 * 12-element Binance array-of-arrays serialization, and RFC 7807 error envelopes per Issue #150.
 */
@SpringBootTest(
        properties = {"marketdata.provider=disabled", "marketdata.binance.seed.enabled=false"})
@AutoConfigureMockMvc
class KlineEndpointIT {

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
    @Autowired private TradeRepository tradeRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM trades");
        tradeRepository.refreshAllContinuousAggregates(
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"));
    }

    @Test
    @DisplayName("GET /klines/{symbol} returns 200 with empty array when no trades exist")
    void getKlines_emptyTable_returns200WithEmptyArray() throws Exception {
        mockMvc.perform(get("/klines/BTC_USDT?interval=1m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination").doesNotExist());
    }

    @Test
    @DisplayName(
            "GET /klines/{symbol} queries TimescaleDB continuous aggregates across intervals in Binance 12-element format")
    void getKlines_seededTrades_returnsBinanceOhlcvAcrossIntervals() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant t0 = Instant.parse("2026-11-01T00:00:00Z");

        // Minute 0: 3 trades -> open=30000, high=31000, low=29500, close=29500, vol=4.5,
        // qvol=136250
        // Minute 1: 1 trade  -> open=30500, close=30500, vol=0.5, qvol=15250
        // Minute 2: 0 trades (sparse gap — omitted)
        // Minute 3: 1 trade  -> open=32000, close=32000, vol=1.0, qvol=32000
        // Minute 5: 1 trade  -> open=31500, close=31500, vol=2.0, qvol=63000
        List<SyntheticTrade> trades =
                List.of(
                        trade(
                                t0.plusSeconds(10),
                                1001L,
                                symbol,
                                "30000.00000000",
                                "1.00000000",
                                "30000.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(30),
                                1002L,
                                symbol,
                                "31000.00000000",
                                "2.00000000",
                                "62000.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(50),
                                1003L,
                                symbol,
                                "29500.00000000",
                                "1.50000000",
                                "44250.00000000",
                                OrderSide.SELL),
                        trade(
                                t0.plusSeconds(70),
                                1004L,
                                symbol,
                                "30500.00000000",
                                "0.50000000",
                                "15250.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(190),
                                1005L,
                                symbol,
                                "32000.00000000",
                                "1.00000000",
                                "32000.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(310),
                                1006L,
                                symbol,
                                "31500.00000000",
                                "2.00000000",
                                "63000.00000000",
                                OrderSide.SELL));

        tradeRepository.batchInsertTrades(trades);
        tradeRepository.refreshAllContinuousAggregates(t0, t0.plus(Duration.ofDays(1)));

        // Verify 1m candles: 4 sparse buckets in chronological ASC order
        mockMvc.perform(get("/klines/BTC_USDT?interval=1m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4))
                .andExpect(jsonPath("$.data[0].length()").value(12))
                .andExpect(jsonPath("$.data[0][0]").value(t0.toEpochMilli()))
                .andExpect(jsonPath("$.data[0][1]").value("30000.00000000"))
                .andExpect(jsonPath("$.data[0][2]").value("31000.00000000"))
                .andExpect(jsonPath("$.data[0][3]").value("29500.00000000"))
                .andExpect(jsonPath("$.data[0][4]").value("29500.00000000"))
                .andExpect(jsonPath("$.data[0][5]").value("4.50000000"))
                .andExpect(jsonPath("$.data[0][6]").value(t0.toEpochMilli() + 59_999L))
                .andExpect(jsonPath("$.data[0][7]").value("136250.00000000"))
                .andExpect(jsonPath("$.data[0][8]").value(3))
                .andExpect(jsonPath("$.data[0][9]").value("0"))
                .andExpect(jsonPath("$.data[0][10]").value("0"))
                .andExpect(jsonPath("$.data[0][11]").value("0"))
                .andExpect(jsonPath("$.data[1][0]").value(t0.plusSeconds(60).toEpochMilli()))
                .andExpect(jsonPath("$.data[2][0]").value(t0.plusSeconds(180).toEpochMilli()))
                .andExpect(jsonPath("$.data[3][0]").value(t0.plusSeconds(300).toEpochMilli()));

        // Verify 5m candles: 2 buckets (00:00 and 00:05)
        mockMvc.perform(get("/klines/BTC_USDT?interval=5m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0][0]").value(t0.toEpochMilli()))
                .andExpect(jsonPath("$.data[0][1]").value("30000.00000000"))
                .andExpect(jsonPath("$.data[0][2]").value("32000.00000000"))
                .andExpect(jsonPath("$.data[0][3]").value("29500.00000000"))
                .andExpect(jsonPath("$.data[0][4]").value("32000.00000000"))
                .andExpect(jsonPath("$.data[0][5]").value("6.00000000"))
                .andExpect(jsonPath("$.data[0][6]").value(t0.toEpochMilli() + 299_999L))
                .andExpect(jsonPath("$.data[0][8]").value(5))
                .andExpect(jsonPath("$.data[1][0]").value(t0.plusSeconds(300).toEpochMilli()))
                .andExpect(jsonPath("$.data[1][5]").value("2.00000000"));

        // Verify higher timeframes: 15m, 1h, 4h, 1d (1 bucket containing all 6 trades)
        for (String interval : List.of("15m", "1h", "4h", "1d")) {
            mockMvc.perform(
                            get("/klines/BTC_USDT")
                                    .param("interval", interval)
                                    .accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(1))
                    .andExpect(jsonPath("$.data[0][0]").value(t0.toEpochMilli()))
                    .andExpect(jsonPath("$.data[0][1]").value("30000.00000000"))
                    .andExpect(jsonPath("$.data[0][2]").value("32000.00000000"))
                    .andExpect(jsonPath("$.data[0][3]").value("29500.00000000"))
                    .andExpect(jsonPath("$.data[0][4]").value("31500.00000000"))
                    .andExpect(jsonPath("$.data[0][5]").value("8.00000000"))
                    .andExpect(jsonPath("$.data[0][7]").value("246500.00000000"))
                    .andExpect(jsonPath("$.data[0][8]").value(6));
        }
    }

    @Test
    @DisplayName(
            "GET /klines/{symbol} handles limit, startTime, endTime windowing and preserves ASC order")
    void getKlines_timeFiltersAndLimit_returnsExpectedWindowsInAscOrder() throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant t0 = Instant.parse("2026-11-02T00:00:00Z");

        List<SyntheticTrade> trades =
                List.of(
                        trade(
                                t0.plusSeconds(10),
                                2001L,
                                symbol,
                                "61000.00000000",
                                "1.00000000",
                                "61000.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(70),
                                2002L,
                                symbol,
                                "62000.00000000",
                                "1.00000000",
                                "62000.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(130),
                                2003L,
                                symbol,
                                "63000.00000000",
                                "1.00000000",
                                "63000.00000000",
                                OrderSide.BUY),
                        trade(
                                t0.plusSeconds(190),
                                2004L,
                                symbol,
                                "64000.00000000",
                                "1.00000000",
                                "64000.00000000",
                                OrderSide.BUY));

        tradeRepository.batchInsertTrades(trades);
        tradeRepository.refreshAllContinuousAggregates(t0, t0.plus(Duration.ofHours(1)));

        // Without startTime: limit=2 returns the LATEST 2 candles (min 2, min 3) in ASC order
        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&limit=2")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0][0]").value(t0.plusSeconds(120).toEpochMilli()))
                .andExpect(jsonPath("$.data[1][0]").value(t0.plusSeconds(180).toEpochMilli()));

        // With endTime only: limit=2 returns latest 2 candles <= endTime (min 1, min 2) in ASC
        // order
        long endAtMin2 = t0.plusSeconds(120).toEpochMilli();
        mockMvc.perform(
                        get("/klines/BTC_USDT")
                                .param("interval", "1m")
                                .param("endTime", String.valueOf(endAtMin2))
                                .param("limit", "2")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0][0]").value(t0.plusSeconds(60).toEpochMilli()))
                .andExpect(jsonPath("$.data[1][0]").value(t0.plusSeconds(120).toEpochMilli()));

        // With startTime + limit=2: returns FIRST 2 candles >= startTime (min 1, min 2)
        long startAtMin1 = t0.plusSeconds(60).toEpochMilli();
        mockMvc.perform(
                        get("/klines/BTC_USDT")
                                .param("interval", "1m")
                                .param("startTime", String.valueOf(startAtMin1))
                                .param("limit", "2")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0][0]").value(t0.plusSeconds(60).toEpochMilli()))
                .andExpect(jsonPath("$.data[1][0]").value(t0.plusSeconds(120).toEpochMilli()));

        // With startTime + endTime inclusive range
        mockMvc.perform(
                        get("/klines/BTC_USDT")
                                .param("interval", "1m")
                                .param("startTime", String.valueOf(startAtMin1))
                                .param("endTime", String.valueOf(endAtMin2))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0][0]").value(t0.plusSeconds(60).toEpochMilli()))
                .andExpect(jsonPath("$.data[1][0]").value(t0.plusSeconds(120).toEpochMilli()));

        // Future startTime returns 200 with empty array
        long futureMs = Instant.parse("2030-01-01T00:00:00Z").toEpochMilli();
        mockMvc.perform(
                        get("/klines/BTC_USDT")
                                .param("interval", "1m")
                                .param("startTime", String.valueOf(futureMs))
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName(
            "GET /klines/{symbol} immediately reflects unmaterialized trades via Real-Time Aggregation")
    void getKlines_unmaterializedTrade_reflectsImmediatelyViaRealTimeAggregation()
            throws Exception {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant liveBucket = Instant.parse("2026-11-20T10:00:00Z");

        tradeRepository.batchInsertTrades(
                List.of(
                        trade(
                                liveBucket.plusSeconds(15),
                                9999L,
                                symbol,
                                "45000.00000000",
                                "0.75000000",
                                "33750.00000000",
                                OrderSide.BUY)));

        mockMvc.perform(get("/klines/btc-usdt?interval=1m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0][0]").value(liveBucket.toEpochMilli()))
                .andExpect(jsonPath("$.data[0][1]").value("45000.00000000"))
                .andExpect(jsonPath("$.data[0][5]").value("0.75000000"))
                .andExpect(jsonPath("$.data[0][8]").value(1));
    }

    @Test
    @DisplayName("GET /klines/{symbol} enforces symbol 404 and 400 validation errors")
    void getKlines_validationErrors_returnProperProblemDetails() throws Exception {
        mockMvc.perform(get("/klines/SOL_USDT?interval=1m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"));

        mockMvc.perform(get("/klines/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        mockMvc.perform(get("/klines/BTC_USDT?interval=2m").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&limit=1001")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&limit=abc")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        mockMvc.perform(
                        get("/klines/BTC_USDT?interval=1m&startTime=2000&endTime=1000")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private static SyntheticTrade trade(
            Instant executedAt,
            long sequence,
            Symbol symbol,
            String price,
            String quantity,
            String quoteQuantity,
            OrderSide makerSide) {
        return new SyntheticTrade(
                executedAt,
                UUID.randomUUID(),
                sequence,
                symbol,
                new BigDecimal(price),
                new BigDecimal(quantity),
                new BigDecimal(quoteQuantity),
                makerSide);
    }
}
