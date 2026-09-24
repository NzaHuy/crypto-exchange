package com.cryptoexchange.wallet;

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
class WalletFlywayMigrationIT {

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> container;

    @SuppressWarnings("resource")
    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (isLocalPostgresReachable()) {
            registry.add(
                    "spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/wallet_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
        } else {
            container =
                    new PostgreSQLContainer<>(TIMESCALE_IMAGE)
                            .withDatabaseName("wallet_db")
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
    @DisplayName("Flyway applies V1 migration successfully on wallet_db")
    void shouldApplyV1MigrationSuccessfully() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).isNotEmpty();
        assertThat(applied[0].getVersion().getVersion()).isEqualTo("1");
        assertThat(applied[0].getDescription()).isEqualTo("init");
        assertThat(applied[0].getState().isApplied()).isTrue();
    }

    @Test
    @DisplayName("wallet_db contains all required tables, constraints, and indexes")
    void shouldContainAllWalletTablesAndConstraints() {
        List<String> tables =
                jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema ="
                                + " 'public'",
                        String.class);

        assertThat(tables)
                .contains(
                        "balances",
                        "ledger_entries",
                        "transactions",
                        "processed_events",
                        "outbox_events");

        // Verify ledger_entries has NO updated_at column (immutability check)
        List<String> ledgerColumns =
                jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_name ="
                                + " 'ledger_entries'",
                        String.class);
        assertThat(ledgerColumns).doesNotContain("updated_at");
        assertThat(ledgerColumns).contains("created_at", "source_type", "source_id");

        // Verify partial index on outbox events
        Integer outboxIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'outbox_events' AND"
                                + " indexname = 'idx_outbox_events_pending'",
                        Integer.class);
        assertThat(outboxIndexCount).isEqualTo(1);
    }
}
