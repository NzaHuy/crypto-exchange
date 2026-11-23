package com.cryptoexchange.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Integration test verifying TimescaleDB Continuous Aggregates (1m to 1d), auto-refresh policies
 * registration, aggregation accuracy, and real-time aggregation.
 */
@SpringBootTest(
        properties = {"marketdata.provider=disabled", "marketdata.binance.seed.enabled=false"})
class CandleContinuousAggregateIT {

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

    @Autowired private TradeRepository tradeRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM trades WHERE symbol = 'BTC_USDT'");
    }

    @Test
    @DisplayName("Verify continuous aggregate background refresh policies exist for all 6 views")
    void shouldRegisterAllContinuousAggregatePolicies() {
        List<String> policyViews =
                jdbcTemplate.queryForList(
                        """
                        SELECT c.view_name
                        FROM timescaledb_information.continuous_aggregates c
                        JOIN timescaledb_information.jobs j
                          ON j.hypertable_name = c.materialization_hypertable_name
                        WHERE j.proc_name = 'policy_refresh_continuous_aggregate'
                        """,
                        String.class);

        assertThat(policyViews)
                .containsExactlyInAnyOrder(
                        "candles_1m",
                        "candles_5m",
                        "candles_15m",
                        "candles_1h",
                        "candles_4h",
                        "candles_1d");
    }

    @Test
    @DisplayName("Verify continuous aggregation across 1m, 5m, 15m, 1h, 4h, and 1d timeframes")
    void shouldAggregateTradesCorrectlyAcrossAllTimeframes() {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant t0 = Instant.parse("2026-11-01T00:00:00Z");

        // Minute 0 trades
        SyntheticTrade t1 =
                new SyntheticTrade(
                        t0.plusSeconds(10),
                        UUID.randomUUID(),
                        1001L,
                        symbol,
                        new BigDecimal("30000.00000000"),
                        new BigDecimal("1.00000000"),
                        new BigDecimal("30000.00000000"),
                        OrderSide.BUY);
        SyntheticTrade t2 =
                new SyntheticTrade(
                        t0.plusSeconds(30),
                        UUID.randomUUID(),
                        1002L,
                        symbol,
                        new BigDecimal("31000.00000000"),
                        new BigDecimal("2.00000000"),
                        new BigDecimal("62000.00000000"),
                        OrderSide.BUY);
        SyntheticTrade t3 =
                new SyntheticTrade(
                        t0.plusSeconds(50),
                        UUID.randomUUID(),
                        1003L,
                        symbol,
                        new BigDecimal("29500.00000000"),
                        new BigDecimal("1.50000000"),
                        new BigDecimal("44250.00000000"),
                        OrderSide.SELL);

        // Minute 1 trade
        SyntheticTrade t4 =
                new SyntheticTrade(
                        t0.plusSeconds(70),
                        UUID.randomUUID(),
                        1004L,
                        symbol,
                        new BigDecimal("30500.00000000"),
                        new BigDecimal("0.50000000"),
                        new BigDecimal("15250.00000000"),
                        OrderSide.BUY);

        // Minute 2 trade
        SyntheticTrade t5 =
                new SyntheticTrade(
                        t0.plusSeconds(120),
                        UUID.randomUUID(),
                        1005L,
                        symbol,
                        new BigDecimal("32000.00000000"),
                        new BigDecimal("1.00000000"),
                        new BigDecimal("32000.00000000"),
                        OrderSide.BUY);

        // Minute 5 trade (in second 5-minute bucket, but within same 15m/1h/4h/1d bucket)
        SyntheticTrade t6 =
                new SyntheticTrade(
                        t0.plusSeconds(310),
                        UUID.randomUUID(),
                        1006L,
                        symbol,
                        new BigDecimal("31500.00000000"),
                        new BigDecimal("2.00000000"),
                        new BigDecimal("63000.00000000"),
                        OrderSide.SELL);

        tradeRepository.batchInsertTrades(List.of(t1, t2, t3, t4, t5, t6));

        // Refresh all 6 continuous aggregates for the historical test window
        tradeRepository.refreshAllContinuousAggregates(t0, t0.plus(Duration.ofDays(1)));

        // 1. Verify 1-minute candle at t0 (Minute 0: t1, t2, t3)
        Map<String, Object> candle1m =
                jdbcTemplate.queryForMap(
                        """
                        SELECT bucket, open, high, low, close, volume, quote_volume, trade_count
                        FROM candles_1m
                        WHERE symbol = 'BTC_USDT' AND bucket = ?::timestamptz
                        """,
                        t0.toString());

        assertThat(candle1m.get("open")).isEqualTo(new BigDecimal("30000.00000000"));
        assertThat(candle1m.get("high")).isEqualTo(new BigDecimal("31000.00000000"));
        assertThat(candle1m.get("low")).isEqualTo(new BigDecimal("29500.00000000"));
        assertThat(candle1m.get("close")).isEqualTo(new BigDecimal("29500.00000000"));
        assertThat(candle1m.get("volume")).isEqualTo(new BigDecimal("4.50000000"));
        assertThat(candle1m.get("quote_volume")).isEqualTo(new BigDecimal("136250.00000000"));
        assertThat(((Number) candle1m.get("trade_count")).longValue()).isEqualTo(3L);

        // 2. Verify 5-minute candle at t0 (Trades t1, t2, t3, t4, t5 within 00:00 - 00:05)
        Map<String, Object> candle5m =
                jdbcTemplate.queryForMap(
                        """
                        SELECT bucket, open, high, low, close, volume, quote_volume, trade_count
                        FROM candles_5m
                        WHERE symbol = 'BTC_USDT' AND bucket = ?::timestamptz
                        """,
                        t0.toString());

        assertThat(candle5m.get("open")).isEqualTo(new BigDecimal("30000.00000000"));
        assertThat(candle5m.get("high")).isEqualTo(new BigDecimal("32000.00000000"));
        assertThat(candle5m.get("low")).isEqualTo(new BigDecimal("29500.00000000"));
        assertThat(candle5m.get("close")).isEqualTo(new BigDecimal("32000.00000000"));
        assertThat(candle5m.get("volume")).isEqualTo(new BigDecimal("6.00000000"));
        assertThat(candle5m.get("quote_volume")).isEqualTo(new BigDecimal("183500.00000000"));
        assertThat(((Number) candle5m.get("trade_count")).longValue()).isEqualTo(5L);

        // 3. Verify higher timeframes: 15m, 1h, 4h, 1d (contain all 6 trades t1..t6)
        List<String> higherViews = List.of("candles_15m", "candles_1h", "candles_4h", "candles_1d");
        for (String view : higherViews) {
            Map<String, Object> higherCandle =
                    jdbcTemplate.queryForMap(
                            "SELECT bucket, open, high, low, close, volume, quote_volume, trade_count FROM "
                                    + view
                                    + " WHERE symbol = 'BTC_USDT' AND bucket = ?::timestamptz",
                            t0.toString());

            assertThat(higherCandle.get("open"))
                    .as("%s open price", view)
                    .isEqualTo(new BigDecimal("30000.00000000"));
            assertThat(higherCandle.get("high"))
                    .as("%s high price", view)
                    .isEqualTo(new BigDecimal("32000.00000000"));
            assertThat(higherCandle.get("low"))
                    .as("%s low price", view)
                    .isEqualTo(new BigDecimal("29500.00000000"));
            assertThat(higherCandle.get("close"))
                    .as("%s close price", view)
                    .isEqualTo(new BigDecimal("31500.00000000"));
            assertThat(higherCandle.get("volume"))
                    .as("%s volume", view)
                    .isEqualTo(new BigDecimal("8.00000000"));
            assertThat(higherCandle.get("quote_volume"))
                    .as("%s quote_volume", view)
                    .isEqualTo(new BigDecimal("246500.00000000"));
            assertThat(((Number) higherCandle.get("trade_count")).longValue())
                    .as("%s trade_count", view)
                    .isEqualTo(6L);
        }
    }

    @Test
    @DisplayName("Verify Real-Time Aggregation immediately reflects trades without manual refresh")
    void shouldSupportRealTimeAggregationWithoutExplicitRefresh() {
        Symbol symbol = Symbol.of("BTC_USDT");
        Instant futureBucket = Instant.parse("2026-11-20T10:00:00Z");

        SyntheticTrade liveTrade =
                new SyntheticTrade(
                        futureBucket.plusSeconds(15),
                        UUID.randomUUID(),
                        9999L,
                        symbol,
                        new BigDecimal("45000.00000000"),
                        new BigDecimal("0.75000000"),
                        new BigDecimal("33750.00000000"),
                        OrderSide.BUY);

        tradeRepository.batchInsertTrades(List.of(liveTrade));

        // Note: We DO NOT call refreshContinuousAggregate!
        // Real-Time Aggregation should dynamically aggregate the unmaterialized trade.
        Map<String, Object> liveCandle =
                jdbcTemplate.queryForMap(
                        """
                        SELECT bucket, open, high, low, close, volume, quote_volume, trade_count
                        FROM candles_1m
                        WHERE symbol = 'BTC_USDT' AND bucket = ?::timestamptz
                        """,
                        futureBucket.toString());

        assertThat(liveCandle.get("open")).isEqualTo(new BigDecimal("45000.00000000"));
        assertThat(liveCandle.get("high")).isEqualTo(new BigDecimal("45000.00000000"));
        assertThat(liveCandle.get("low")).isEqualTo(new BigDecimal("45000.00000000"));
        assertThat(liveCandle.get("close")).isEqualTo(new BigDecimal("45000.00000000"));
        assertThat(liveCandle.get("volume")).isEqualTo(new BigDecimal("0.75000000"));
        assertThat(liveCandle.get("quote_volume")).isEqualTo(new BigDecimal("33750.00000000"));
        assertThat(((Number) liveCandle.get("trade_count")).longValue()).isEqualTo(1L);
    }
}
