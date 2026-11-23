package com.cryptoexchange.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
class MarketDataFlywayMigrationIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> container;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (isLocalPostgresReachable()) {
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
            container = pg;
            registry.add("spring.datasource.url", container::getJdbcUrl);
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
            registry.add("spring.datasource.hikari.maximum-pool-size", () -> "3");
            registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        }
    }

    @AfterAll
    static void tearDown() {
        if (container != null) {
            container.stop();
        }
    }

    private static boolean isLocalPostgresReachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", 5432), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Autowired private Flyway flyway;

    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Flyway applies V1, V2, and V3 migrations successfully on marketdata_db")
    void shouldApplyMigrationsSuccessfully() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSizeGreaterThanOrEqualTo(3);
        assertThat(applied[0].getVersion().getVersion()).isEqualTo("1");
        assertThat(applied[0].getDescription()).isEqualTo("init");
        assertThat(applied[0].getState().isApplied()).isTrue();

        assertThat(applied[1].getVersion().getVersion()).isEqualTo("2");
        assertThat(applied[1].getDescription()).isEqualTo("optimize trades sequence index");
        assertThat(applied[1].getState().isApplied()).isTrue();

        assertThat(applied[2].getVersion().getVersion()).isEqualTo("3");
        assertThat(applied[2].getDescription())
                .isEqualTo("timescaledb continuous aggregates and policies");
        assertThat(applied[2].getState().isApplied()).isTrue();
    }

    @Test
    @DisplayName(
            "marketdata_db contains trades hypertable, continuous aggregates, and composite index")
    void shouldContainTradesHypertableAndContinuousAggregates() {
        List<String> tables =
                jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema ="
                                + " 'public'",
                        String.class);

        assertThat(tables).contains("trades", "processed_events");

        // Verify trades is registered as TimescaleDB hypertable
        Integer hypertableCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM timescaledb_information.hypertables WHERE"
                                + " hypertable_name = 'trades'",
                        Integer.class);
        assertThat(hypertableCount).isEqualTo(1);

        // Verify all 6 continuous aggregate views are registered in TimescaleDB metadata
        List<String> caggViews =
                jdbcTemplate.queryForList(
                        "SELECT view_name FROM timescaledb_information.continuous_aggregates",
                        String.class);
        assertThat(caggViews)
                .containsExactlyInAnyOrder(
                        "candles_1m",
                        "candles_5m",
                        "candles_15m",
                        "candles_1h",
                        "candles_4h",
                        "candles_1d");

        // Verify composite index on trades table
        List<String> tradesIndexes =
                jdbcTemplate.queryForList(
                        "SELECT indexname FROM pg_indexes WHERE tablename = 'trades'",
                        String.class);
        assertThat(tradesIndexes).contains("idx_trades_symbol_executed_at_seq");

        // Verify compound indexes on all continuous aggregate materialized views
        for (String viewName : caggViews) {
            List<String> viewIndexes =
                    jdbcTemplate.queryForList(
                            "SELECT indexname FROM pg_indexes WHERE indexname = ?",
                            String.class,
                            "idx_" + viewName + "_symbol_bucket");
            assertThat(viewIndexes).contains("idx_" + viewName + "_symbol_bucket");
        }

        // Verify Real-Time Aggregation is enabled (materialized_only = false) for all continuous
        // aggregates
        for (String viewName : caggViews) {
            Boolean materializedOnly =
                    jdbcTemplate.queryForObject(
                            "SELECT materialized_only FROM timescaledb_information.continuous_aggregates WHERE view_name = ?",
                            Boolean.class,
                            viewName);
            assertThat(materializedOnly).isFalse();
        }
    }
}
