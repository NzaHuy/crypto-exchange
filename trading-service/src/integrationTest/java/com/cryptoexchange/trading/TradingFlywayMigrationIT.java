package com.cryptoexchange.trading;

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
class TradingFlywayMigrationIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> container;

    @SuppressWarnings("resource")
    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (isLocalPostgresReachable()) {
            registry.add(
                    "spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/trading_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
        } else {
            container =
                    new PostgreSQLContainer<>(TIMESCALE_IMAGE)
                            .withDatabaseName("trading_db")
                            .withUsername("crypto_admin")
                            .withPassword("crypto_secret");
            container.start();
            registry.add("spring.datasource.url", container::getJdbcUrl);
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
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
    @DisplayName("Flyway applies V1 migration successfully on trading_db")
    void shouldApplyV1MigrationSuccessfully() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).isNotEmpty();
        assertThat(applied[0].getVersion().getVersion()).isEqualTo("1");
        assertThat(applied[0].getDescription()).isEqualTo("init");
        assertThat(applied[0].getState().isApplied()).isTrue();
    }

    @Test
    @DisplayName("trading_db contains all required tables and indexes")
    void shouldContainAllTradingTablesAndIndexes() {
        List<String> tables =
                jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema ="
                                + " 'public'",
                        String.class);

        assertThat(tables)
                .contains("trading_pairs", "orders", "trades", "processed_events", "outbox_events");

        // Verify partial unique index on orders client_order_id
        Integer orderClientIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'orders' AND indexname ="
                                + " 'uq_orders_user_client_order_id'",
                        Integer.class);
        assertThat(orderClientIndexCount).isEqualTo(1);

        // Verify filled_quote_quantity column exists and filled_quote_qty does not
        List<String> orderColumns =
                jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_name = 'orders'",
                        String.class);
        assertThat(orderColumns).contains("filled_quote_quantity", "filled_quantity");
        assertThat(orderColumns).doesNotContain("filled_quote_qty");

        // Verify partial index on pending outbox events
        Integer outboxIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'outbox_events' AND"
                                + " indexname = 'idx_outbox_events_pending'",
                        Integer.class);
        assertThat(outboxIndexCount).isEqualTo(1);
    }
}
