package com.cryptoexchange.marketdata.seeder;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.marketdata.client.binance.config.BinanceProperties;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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
 * End-to-end integration test verifying historical candle seeding from mock Binance REST API into
 * TimescaleDB hypertable trades, continuous aggregate materialization, and idempotency.
 */
@SpringBootTest(
        properties = {"marketdata.provider=disabled", "marketdata.binance.seed.enabled=false"})
class BinanceHistoricalCandleSeederIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> postgresContainer;
    private static GenericContainer<?> redisContainer;
    private static MockWebServer mockWebServer;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        try {
            mockWebServer = new MockWebServer();
            mockWebServer.start();
        } catch (IOException e) {
            throw new RuntimeException("Failed to start MockWebServer", e);
        }

        registry.add("marketdata.binance.rest-base-url", () -> mockWebServer.url("/").toString());
        registry.add("marketdata.binance.seed.pacing-delay", () -> "0ms");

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
    static void tearDown() throws IOException {
        if (mockWebServer != null) {
            mockWebServer.shutdown();
        }
        if (redisContainer != null) {
            redisContainer.stop();
        }
        if (postgresContainer != null) {
            postgresContainer.stop();
        }
    }

    @Autowired private BinanceHistoricalCandleSeeder seeder;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private BinanceProperties properties;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM trades WHERE symbol = 'BTC_USDT'");
    }

    @Test
    @DisplayName(
            "Should seed historical candles into trades hypertable, materialize continuous aggregate, and be idempotent")
    void shouldSeedHistoricalCandlesAndMaterializeAggregate() {
        Symbol symbol = Symbol.of("BTC_USDT");
        BinanceProperties.SeedProperties seed = properties.getSeed();
        seed.setDays(7);
        seed.setBatchSize(100);
        properties.setSeed(seed);

        Instant open1 = Instant.now().minus(Duration.ofDays(7)).truncatedTo(ChronoUnit.MINUTES);
        Instant close1 = open1.plusSeconds(59);
        Instant open2 = open1.plusSeconds(60);
        Instant close2 = open2.plusSeconds(59);

        String mockKlinesJson =
                String.format(
                        "[[%d, \"30000.00\", \"30500.00\", \"29800.00\", \"30200.00\", \"10.00000000\", %d, \"301000.00000000\", 50, \"5.0\", \"150000.0\", \"0\"],"
                                + " [%d, \"30200.00\", \"30400.00\", \"30100.00\", \"30350.00\", \"8.00000000\", %d, \"242000.00000000\", 40, \"4.0\", \"121000.0\", \"0\"]]",
                        open1.toEpochMilli(),
                        close1.toEpochMilli(),
                        open2.toEpochMilli(),
                        close2.toEpochMilli());

        // Response 1: 2 klines (since 2 < batchSize 100, seeder finishes pagination)
        mockWebServer.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/json")
                        .setHeader("x-mbx-used-weight-1m", "10")
                        .setBody(mockKlinesJson));

        // Act 1: Seed data
        seeder.seedSymbol(symbol);

        // Assert 1: Verify trades hypertable contains 8 rows (2 klines * 4 synthetic trades)
        Integer tradeCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trades WHERE symbol = 'BTC_USDT'", Integer.class);
        assertThat(tradeCount).isEqualTo(8);

        // Assert 2: Verify continuous aggregate candles_1m has materialized the 2 candles correctly
        List<Map<String, Object>> candles =
                jdbcTemplate.queryForList(
                        "SELECT open, high, low, close, volume, quote_volume, trade_count FROM"
                                + " candles_1m WHERE symbol = 'BTC_USDT' ORDER BY bucket ASC");

        assertThat(candles).hasSize(2);

        Map<String, Object> c1 = candles.get(0);
        assertThat(new BigDecimal(c1.get("open").toString())).isEqualByComparingTo("30000.00");
        assertThat(new BigDecimal(c1.get("high").toString())).isEqualByComparingTo("30500.00");
        assertThat(new BigDecimal(c1.get("low").toString())).isEqualByComparingTo("29800.00");
        assertThat(new BigDecimal(c1.get("close").toString())).isEqualByComparingTo("30200.00");
        assertThat(new BigDecimal(c1.get("volume").toString())).isEqualByComparingTo("10.00000000");
        assertThat(new BigDecimal(c1.get("quote_volume").toString()))
                .isEqualByComparingTo("301000.00000000");
        assertThat(((Number) c1.get("trade_count")).longValue()).isEqualTo(4L);

        Map<String, Object> c2 = candles.get(1);
        assertThat(new BigDecimal(c2.get("open").toString())).isEqualByComparingTo("30200.00");
        assertThat(new BigDecimal(c2.get("high").toString())).isEqualByComparingTo("30400.00");
        assertThat(new BigDecimal(c2.get("low").toString())).isEqualByComparingTo("30100.00");
        assertThat(new BigDecimal(c2.get("close").toString())).isEqualByComparingTo("30350.00");
        assertThat(new BigDecimal(c2.get("volume").toString())).isEqualByComparingTo("8.00000000");
        assertThat(new BigDecimal(c2.get("quote_volume").toString()))
                .isEqualByComparingTo("242000.00000000");
        assertThat(((Number) c2.get("trade_count")).longValue()).isEqualTo(4L);

        int requestsAfterAct1 = mockWebServer.getRequestCount();
        assertThat(requestsAfterAct1).isEqualTo(1);

        // Act 2: Idempotency test — Run seeder again
        seeder.seedSymbol(symbol);

        // Assert 3: Verified that no additional network requests were made because data was already
        // seeded
        assertThat(mockWebServer.getRequestCount()).isEqualTo(requestsAfterAct1);

        // Trade count should remain exactly 8 without duplicate insertion
        Integer tradeCountAfterSecondRun =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trades WHERE symbol = 'BTC_USDT'", Integer.class);
        assertThat(tradeCountAfterSecondRun).isEqualTo(8);
    }
}
