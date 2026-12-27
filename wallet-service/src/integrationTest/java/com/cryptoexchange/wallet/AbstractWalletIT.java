package com.cryptoexchange.wallet;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Reusable abstract base class for wallet-service integration tests.
 *
 * <p>Manages database connectivity for integration testing, prioritizing local development
 * PostgreSQL on port 5432 and falling back to an on-demand PostgreSQL Testcontainer.
 */
@SpringBootTest(
        properties = {
            "spring.kafka.listener.auto-startup=false",
            "wallet.balance-events.enabled=false"
        })
public abstract class AbstractWalletIT {

    private static final Logger log = LoggerFactory.getLogger(AbstractWalletIT.class);

    private static final DockerImageName TIMESCALE_IMAGE =
            DockerImageName.parse("timescale/timescaledb:2.16.1-pg16")
                    .asCompatibleSubstituteFor("postgres");

    private static PostgreSQLContainer<?> container;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        if (isLocalPostgresReachable()) {
            log.info("Local PostgreSQL reachable on port 5432. Reusing local wallet_db instance.");
            registry.add(
                    "spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/wallet_db");
            registry.add("spring.datasource.username", () -> "crypto_admin");
            registry.add("spring.datasource.password", () -> "crypto_secret");
        } else {
            log.info("Local PostgreSQL not reachable on port 5432. Starting Testcontainer...");
            synchronized (AbstractWalletIT.class) {
                if (container == null || !container.isRunning()) {
                    PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(TIMESCALE_IMAGE);
                    pg.withDatabaseName("wallet_db");
                    pg.withUsername("crypto_admin");
                    pg.withPassword("crypto_secret");
                    pg.start();
                    container = pg;
                }
            }
            registry.add("spring.datasource.url", container::getJdbcUrl);
            registry.add("spring.datasource.username", container::getUsername);
            registry.add("spring.datasource.password", container::getPassword);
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

    @Autowired protected JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUpBase() {
        cleanDatabase();
    }

    /** Truncates wallet tables in dependency order with trigger bypass to ensure test isolation. */
    protected void cleanDatabase() {
        jdbcTemplate.execute("ALTER TABLE ledger_entries DISABLE TRIGGER ALL");
        try {
            jdbcTemplate.execute(
                    "TRUNCATE TABLE ledger_entries, transactions, processed_events, outbox_events, order_settlements,"
                            + " balances CASCADE");
        } finally {
            jdbcTemplate.execute("ALTER TABLE ledger_entries ENABLE TRIGGER ALL");
        }
    }

    /** Helper to seed a valid balance record. */
    protected void seedBalance(
            UUID balanceId, UUID userId, String asset, BigDecimal available, BigDecimal locked) {
        jdbcTemplate.update(
                "INSERT INTO balances (id, user_id, asset, available, locked, version) VALUES (?,"
                        + " ?, ?, ?, ?, ?)",
                balanceId,
                userId,
                asset,
                available,
                locked,
                0L);
    }

    /** Immutable fixture record encapsulating ledger entry parameters. */
    public record LedgerEntryFixture(
            UUID entryId,
            UUID userId,
            String asset,
            String entryType,
            BigDecimal amount,
            String direction,
            BigDecimal balanceAfter,
            BigDecimal lockedAfter,
            String sourceType,
            String sourceId) {

        public static LedgerEntryFixture of(
                UUID entryId,
                UUID userId,
                String asset,
                String entryType,
                BigDecimal amount,
                String direction,
                BigDecimal balanceAfter,
                BigDecimal lockedAfter) {
            return new LedgerEntryFixture(
                    entryId,
                    userId,
                    asset,
                    entryType,
                    amount,
                    direction,
                    balanceAfter,
                    lockedAfter,
                    "BLOCKCHAIN_TX",
                    "tx-hash-default");
        }
    }

    /** Helper to seed a valid ledger entry using fixture record. */
    protected void seedLedgerEntry(LedgerEntryFixture fixture) {
        jdbcTemplate.update(
                "INSERT INTO ledger_entries (id, user_id, asset, entry_type, amount, direction,"
                        + " balance_after, locked_after, source_type, source_id, description) VALUES"
                        + " (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                fixture.entryId(),
                fixture.userId(),
                fixture.asset(),
                fixture.entryType(),
                fixture.amount(),
                fixture.direction(),
                fixture.balanceAfter(),
                fixture.lockedAfter(),
                fixture.sourceType(),
                fixture.sourceId(),
                "Test ledger entry");
    }
}
