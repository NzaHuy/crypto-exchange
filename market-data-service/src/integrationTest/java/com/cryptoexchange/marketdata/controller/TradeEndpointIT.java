package com.cryptoexchange.marketdata.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Timestamp;
import java.time.Instant;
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
 * End-to-end integration test for public Market Data REST recent trades endpoint.
 *
 * <p>Validates full lifecycle: seeding TimescaleDB trades hypertable via {@link JdbcTemplate},
 * dispatching HTTP requests to {@code /trades/{symbol}}, and verifying deterministic ordering,
 * string decimal precision formatting, boundary limits, and RFC 7807 problem details envelopes per
 * Issue #40.
 */
@SpringBootTest(
        properties = {"marketdata.provider=disabled", "marketdata.binance.seed.enabled=false"})
@AutoConfigureMockMvc
class TradeEndpointIT {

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

    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM trades");
    }

    @Test
    @DisplayName("GET /trades/{symbol} returns empty array when no trades exist for supported pair")
    void getRecentTrades_emptyTable_returns200WithEmptyArray() throws Exception {
        mockMvc.perform(get("/trades/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName(
            "GET /trades/{symbol}?limit=3 returns 3 most recent trades ordered by executed_at DESC")
    void getRecentTrades_seededTradesWithLimit_returnsOrderedTrades() throws Exception {
        Instant baseTime = Instant.parse("2026-10-13T03:00:00Z");

        UUID id1 = UUID.fromString("01927cb0-0001-7000-8000-000000000001");
        UUID id2 = UUID.fromString("01927cb0-0002-7000-8000-000000000002");
        UUID id3 = UUID.fromString("01927cb0-0003-7000-8000-000000000003");
        UUID id4 = UUID.fromString("01927cb0-0004-7000-8000-000000000004");

        insertTrade(
                baseTime.plusSeconds(10),
                id1,
                101L,
                "BTC_USDT",
                "65000.00",
                "0.10",
                "6500.00",
                "BUY");
        insertTrade(
                baseTime.plusSeconds(20),
                id2,
                102L,
                "BTC_USDT",
                "65100.00",
                "0.20",
                "13020.00",
                "SELL");
        insertTrade(
                baseTime.plusSeconds(30),
                id3,
                103L,
                "BTC_USDT",
                "65200.00",
                "0.30",
                "19560.00",
                "BUY");
        insertTrade(
                baseTime.plusSeconds(40),
                id4,
                104L,
                "BTC_USDT",
                "65300.00",
                "0.40",
                "26120.00",
                "SELL");

        mockMvc.perform(get("/trades/BTC_USDT?limit=3").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(3))
                // First trade in response must be id4 (t=40s, newest)
                .andExpect(jsonPath("$.data[0].id").value(id4.toString()))
                .andExpect(jsonPath("$.data[0].sequence").value(104))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].price").value("65300.00000000"))
                .andExpect(jsonPath("$.data[0].quantity").value("0.40000000"))
                .andExpect(jsonPath("$.data[0].quoteQuantity").value("26120.00000000"))
                .andExpect(jsonPath("$.data[0].makerSide").value("SELL"))
                .andExpect(jsonPath("$.data[0].isBuyerMaker").value(false))
                // Second trade must be id3 (t=30s)
                .andExpect(jsonPath("$.data[1].id").value(id3.toString()))
                .andExpect(jsonPath("$.data[1].sequence").value(103))
                .andExpect(jsonPath("$.data[1].makerSide").value("BUY"))
                .andExpect(jsonPath("$.data[1].isBuyerMaker").value(true))
                // Third trade must be id2 (t=20s)
                .andExpect(jsonPath("$.data[2].id").value(id2.toString()))
                .andExpect(jsonPath("$.data[2].sequence").value(102));
    }

    @Test
    @DisplayName(
            "GET /trades/{symbol} resolves ties using trade_sequence DESC when executed_at matches")
    void getRecentTrades_identicalTimestamps_orderedByTradeSequenceDesc() throws Exception {
        Instant sameTimestamp = Instant.parse("2026-10-13T03:30:00Z");

        UUID idLowSeq = UUID.fromString("01927cb0-0010-7000-8000-000000000001");
        UUID idHighSeq = UUID.fromString("01927cb0-0020-7000-8000-000000000002");

        insertTrade(
                sameTimestamp, idLowSeq, 500L, "BTC_USDT", "65000.00", "0.10", "6500.00", "BUY");
        insertTrade(
                sameTimestamp, idHighSeq, 501L, "BTC_USDT", "65000.00", "0.15", "9750.00", "SELL");

        mockMvc.perform(get("/trades/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(idHighSeq.toString()))
                .andExpect(jsonPath("$.data[0].sequence").value(501))
                .andExpect(jsonPath("$.data[1].id").value(idLowSeq.toString()))
                .andExpect(jsonPath("$.data[1].sequence").value(500));
    }

    @Test
    @DisplayName(
            "GET /trades/{symbol} defaults to limit=50 and truncates older trades when >50 exist")
    void getRecentTrades_defaultLimit50_truncatesOlderTrades() throws Exception {
        Instant baseTime = Instant.parse("2026-10-13T01:00:00Z");

        for (int i = 1; i <= 55; i++) {
            UUID id = UUID.randomUUID();
            insertTrade(
                    baseTime.plusSeconds(i),
                    id,
                    (long) i,
                    "BTC_USDT",
                    "65000.00",
                    "0.01",
                    "650.00",
                    i % 2 == 0 ? "BUY" : "SELL");
        }

        mockMvc.perform(get("/trades/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(50))
                .andExpect(jsonPath("$.data[0].sequence").value(55))
                .andExpect(jsonPath("$.data[49].sequence").value(6));
    }

    @Test
    @DisplayName("GET /trades/{symbol} normalizes casing and hyphens")
    void getRecentTrades_normalizedInput_returns200() throws Exception {
        Instant time = Instant.parse("2026-10-13T03:00:00Z");
        UUID id = UUID.randomUUID();
        insertTrade(time, id, 1L, "BTC_USDT", "65000.00", "1.00", "65000.00", "BUY");

        mockMvc.perform(get("/trades/btc-usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"));

        mockMvc.perform(get("/trades/btc_usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"));
    }

    @Test
    @DisplayName(
            "GET /trades/{symbol} returns 404 with TRADING_PAIR_NOT_FOUND when symbol is unsupported")
    void getRecentTrades_unsupportedSymbol_returns404() throws Exception {
        mockMvc.perform(get("/trades/SOL_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair 'SOL_USDT' is not supported"));
    }

    @Test
    @DisplayName(
            "GET /trades/{symbol} returns 400 with INVALID_INPUT when limit is outside [1, 500]")
    void getRecentTrades_invalidLimit_returns400() throws Exception {
        mockMvc.perform(get("/trades/BTC_USDT?limit=0").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Query parameter 'limit' must be between 1 and 500 (received 0)"));

        mockMvc.perform(get("/trades/BTC_USDT?limit=501").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(
                        jsonPath("$.message")
                                .value(
                                        "Query parameter 'limit' must be between 1 and 500 (received 501)"));
    }

    private void insertTrade(
            Instant executedAt,
            UUID tradeId,
            long tradeSequence,
            String symbol,
            String price,
            String quantity,
            String quoteQuantity,
            String makerSide) {
        String sql =
                """
                INSERT INTO trades (executed_at, trade_id, trade_sequence, symbol, price, quantity, quote_quantity, maker_side)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        jdbcTemplate.update(
                sql,
                Timestamp.from(executedAt),
                tradeId,
                tradeSequence,
                symbol,
                new BigDecimal(price),
                new BigDecimal(quantity),
                new BigDecimal(quoteQuantity),
                makerSide);
    }
}
