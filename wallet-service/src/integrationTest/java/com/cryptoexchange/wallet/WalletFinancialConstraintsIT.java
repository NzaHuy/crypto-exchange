package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Integration test suite auditing and hardening wallet-service financial constraints.
 *
 * <p>Validates database-level invariants on PostgreSQL: non-negative balances, append-only ledger
 * immutability triggers (UPDATE, DELETE, and TRUNCATE), referential integrity (foreign keys),
 * composite unique constraints, valid ledger entry types/directions, and thread-bound concurrent
 * overdraft & deadlock prevention.
 */
class WalletFinancialConstraintsIT extends AbstractWalletIT {

    private static final String BTC = "BTC";
    private static final String USDT = "USDT";

    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("FC-01: PostgreSQL strictly rejects negative available balance")
    void fc01_rejectsNegativeAvailableBalance() {
        UUID balanceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        // 1. Direct INSERT with negative available balance MUST fail
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO balances (id, user_id, asset, available,"
                                                + " locked, version) VALUES (?, ?, ?, ?, ?, ?)",
                                        balanceId,
                                        userId,
                                        USDT,
                                        new BigDecimal("-1.00000000"),
                                        BigDecimal.ZERO,
                                        0L))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_balances_available_non_negative");

        // 2. Initializing valid balance then attempting UPDATE below zero MUST also fail
        seedBalance(balanceId, userId, USDT, new BigDecimal("10.00000000"), BigDecimal.ZERO);

        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "UPDATE balances SET available = ? WHERE id = ?",
                                        new BigDecimal("-0.00000001"),
                                        balanceId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_balances_available_non_negative");

        // Balance remains unchanged
        BigDecimal available =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE id = ?", BigDecimal.class, balanceId);
        assertThat(available).isEqualByComparingTo("10.00000000");
    }

    @Test
    @DisplayName("FC-02: PostgreSQL strictly rejects negative locked balance")
    void fc02_rejectsNegativeLockedBalance() {
        UUID balanceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        // 1. Initial INSERT with negative locked MUST fail
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO balances (id, user_id, asset, available,"
                                                + " locked, version) VALUES (?, ?, ?, ?, ?, ?)",
                                        balanceId,
                                        userId,
                                        BTC,
                                        new BigDecimal("5.00000000"),
                                        new BigDecimal("-0.00000001"),
                                        0L))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_balances_locked_non_negative");

        // 2. Initializing valid balance then attempting UPDATE locked below zero MUST also fail
        seedBalance(balanceId, userId, BTC, new BigDecimal("5.00000000"), BigDecimal.ZERO);

        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "UPDATE balances SET locked = ? WHERE id = ?",
                                        new BigDecimal("-0.00000001"),
                                        balanceId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_balances_locked_non_negative");

        // Locked balance remains unchanged
        BigDecimal locked =
                jdbcTemplate.queryForObject(
                        "SELECT locked FROM balances WHERE id = ?", BigDecimal.class, balanceId);
        assertThat(locked).isEqualByComparingTo("0.00000000");
    }

    @Test
    @DisplayName(
            "FC-03: PostgreSQL trigger prevents any UPDATE mutation on immutable ledger_entries")
    void fc03_triggerPreventsLedgerEntryUpdate() {
        UUID userId = UUID.randomUUID();
        UUID balanceId = UUID.randomUUID();
        UUID ledgerId = UUID.randomUUID();

        seedBalance(balanceId, userId, USDT, new BigDecimal("100.00000000"), BigDecimal.ZERO);
        seedLedgerEntry(
                new LedgerEntryFixture(
                        ledgerId,
                        userId,
                        USDT,
                        "DEPOSIT",
                        new BigDecimal("100.00000000"),
                        "CREDIT",
                        new BigDecimal("100.00000000"),
                        BigDecimal.ZERO,
                        "BLOCKCHAIN_TX",
                        "tx-hash-112233"));

        // Attempting to UPDATE ledger entry MUST trigger an exception
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "UPDATE ledger_entries SET amount = ? WHERE id = ?",
                                        new BigDecimal("99999.00000000"),
                                        ledgerId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ledger_entries is append-only");

        // Verify amount was untouched
        BigDecimal amount =
                jdbcTemplate.queryForObject(
                        "SELECT amount FROM ledger_entries WHERE id = ?",
                        BigDecimal.class,
                        ledgerId);
        assertThat(amount).isEqualByComparingTo("100.00000000");
    }

    @Test
    @DisplayName(
            "FC-04: PostgreSQL trigger prevents any DELETE mutation on immutable ledger_entries")
    void fc04_triggerPreventsLedgerEntryDelete() {
        UUID userId = UUID.randomUUID();
        UUID balanceId = UUID.randomUUID();
        UUID ledgerId = UUID.randomUUID();

        seedBalance(balanceId, userId, BTC, new BigDecimal("2.50000000"), BigDecimal.ZERO);
        seedLedgerEntry(
                new LedgerEntryFixture(
                        ledgerId,
                        userId,
                        BTC,
                        "DEPOSIT",
                        new BigDecimal("2.50000000"),
                        "CREDIT",
                        new BigDecimal("2.50000000"),
                        BigDecimal.ZERO,
                        "BLOCKCHAIN_TX",
                        "tx-hash-445566"));

        // Attempting to DELETE ledger entry MUST trigger an exception
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "DELETE FROM ledger_entries WHERE id = ?", ledgerId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ledger_entries is append-only");

        // Verify record is preserved
        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE id = ?",
                        Integer.class,
                        ledgerId);
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("FC-04b: PostgreSQL trigger prevents TRUNCATE on immutable ledger_entries")
    void fc04b_triggerPreventsLedgerEntryTruncate() {
        UUID userId = UUID.randomUUID();
        seedBalance(UUID.randomUUID(), userId, BTC, BigDecimal.TEN, BigDecimal.ZERO);
        seedLedgerEntry(
                new LedgerEntryFixture(
                        UUID.randomUUID(),
                        userId,
                        BTC,
                        "DEPOSIT",
                        BigDecimal.ONE,
                        "CREDIT",
                        BigDecimal.ONE,
                        BigDecimal.ZERO,
                        "BLOCKCHAIN_TX",
                        "tx-trunc"));

        assertThatThrownBy(() -> jdbcTemplate.execute("TRUNCATE TABLE ledger_entries"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ledger_entries is append-only");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00000000", "-10.00000000"})
    @DisplayName("FC-05: Non-positive amount in ledger_entries is strictly rejected")
    void fc05_rejectsNonPositiveLedgerAmount(String invalidAmount) {
        UUID userId = UUID.randomUUID();
        UUID balanceId = UUID.randomUUID();

        seedBalance(balanceId, userId, USDT, BigDecimal.ZERO, BigDecimal.ZERO);

        assertThatThrownBy(
                        () ->
                                seedLedgerEntry(
                                        new LedgerEntryFixture(
                                                UUID.randomUUID(),
                                                userId,
                                                USDT,
                                                "DEPOSIT",
                                                new BigDecimal(invalidAmount),
                                                "CREDIT",
                                                BigDecimal.ZERO,
                                                BigDecimal.ZERO,
                                                "BLOCKCHAIN_TX",
                                                "tx-invalid")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_ledger_entries_amount_positive");
    }

    @Test
    @DisplayName("FC-06: Foreign key constraint rejects orphan ledger entries without balance row")
    void fc06_foreignKeyRejectsOrphanLedgerEntries() {
        UUID unassociatedUserId = UUID.randomUUID();

        // Inserting ledger entry for (user, asset) with no matching balance row MUST fail
        assertThatThrownBy(
                        () ->
                                seedLedgerEntry(
                                        new LedgerEntryFixture(
                                                UUID.randomUUID(),
                                                unassociatedUserId,
                                                USDT,
                                                "DEPOSIT",
                                                new BigDecimal("50.00000000"),
                                                "CREDIT",
                                                new BigDecimal("50.00000000"),
                                                BigDecimal.ZERO,
                                                "ORPHAN_SOURCE",
                                                "src-123")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_ledger_entries_balance");
    }

    @Test
    @DisplayName(
            "FC-07: Composite unique constraint rejects duplicate balance for same (user, asset)")
    void fc07_rejectsDuplicateUserAssetBalance() {
        UUID userId = UUID.randomUUID();

        seedBalance(UUID.randomUUID(), userId, BTC, BigDecimal.ONE, BigDecimal.ZERO);

        // Second row for same userId and asset MUST fail unique constraint
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO balances (id, user_id, asset, available,"
                                                + " locked, version) VALUES (?, ?, ?, ?, ?, ?)",
                                        UUID.randomUUID(),
                                        userId,
                                        BTC,
                                        BigDecimal.ZERO,
                                        BigDecimal.ZERO,
                                        0L))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_balances_user_asset");
    }

    @Test
    @DisplayName("FC-08: Invalid entry_type and direction are rejected by CHECK constraints")
    void fc08_rejectsInvalidLedgerTypesAndDirections() {
        UUID userId = UUID.randomUUID();
        UUID balanceId = UUID.randomUUID();

        seedBalance(balanceId, userId, USDT, new BigDecimal("100.00000000"), BigDecimal.ZERO);

        // Invalid entry_type
        assertThatThrownBy(
                        () ->
                                seedLedgerEntry(
                                        new LedgerEntryFixture(
                                                UUID.randomUUID(),
                                                userId,
                                                USDT,
                                                "STOLEN_FUNDS",
                                                new BigDecimal("10.00000000"),
                                                "DEBIT",
                                                new BigDecimal("90.00000000"),
                                                BigDecimal.ZERO,
                                                "ILLEGAL",
                                                "none")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_ledger_entries_type");

        // Invalid direction
        assertThatThrownBy(
                        () ->
                                seedLedgerEntry(
                                        new LedgerEntryFixture(
                                                UUID.randomUUID(),
                                                userId,
                                                USDT,
                                                "HOLD_PLACE",
                                                new BigDecimal("10.00000000"),
                                                "FORWARD",
                                                new BigDecimal("90.00000000"),
                                                new BigDecimal("10.00000000"),
                                                "ORDER",
                                                "ord-1")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_ledger_entries_direction");
    }

    @Test
    @DisplayName(
            "FC-09: Kafka idempotency table rejects duplicate event within same consumer group")
    void fc09_rejectsDuplicateProcessedEvent() {
        String eventId = "evt-unique-12345";
        String consumerGroup = "wallet-settlement-group";

        jdbcTemplate.update(
                "INSERT INTO processed_events (event_id, consumer_group) VALUES (?, ?)",
                eventId,
                consumerGroup);

        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO processed_events (event_id, consumer_group)"
                                                + " VALUES (?, ?)",
                                        eventId,
                                        consumerGroup))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("FC-10: Outbox events table enforces valid status values")
    void fc10_rejectsInvalidOutboxStatus() {
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO outbox_events (id, aggregate_type,"
                                                + " aggregate_id, event_type, topic, partition_key,"
                                                + " payload, status) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb,"
                                                + " ?)",
                                        UUID.randomUUID(),
                                        "Balance",
                                        UUID.randomUUID().toString(),
                                        "BalanceReservedEvent",
                                        "wallet.balance-reserved",
                                        "user-1",
                                        "{\"amount\":\"100\"}",
                                        "INVALID_STATUS"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_wallet_outbox_status");
    }

    @Test
    @DisplayName("FC-11: Transactions table enforces positive amount and valid enum constraints")
    void fc11_validatesTransactionsConstraints() {
        UUID userId = UUID.randomUUID();

        // Non-positive amount
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO transactions (id, user_id, type, asset,"
                                                + " amount, status) VALUES (?, ?, ?, ?, ?, ?)",
                                        UUID.randomUUID(),
                                        userId,
                                        "DEPOSIT",
                                        USDT,
                                        BigDecimal.ZERO,
                                        "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transactions_amount_positive");

        // Invalid type
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO transactions (id, user_id, type, asset,"
                                                + " amount, status) VALUES (?, ?, ?, ?, ?, ?)",
                                        UUID.randomUUID(),
                                        userId,
                                        "AIRDROP",
                                        USDT,
                                        BigDecimal.TEN,
                                        "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transactions_type");

        // Invalid status
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO transactions (id, user_id, type, asset,"
                                                + " amount, status) VALUES (?, ?, ?, ?, ?, ?)",
                                        UUID.randomUUID(),
                                        userId,
                                        "WITHDRAWAL",
                                        USDT,
                                        BigDecimal.TEN,
                                        "PROCESSING"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_transactions_status");
    }

    @Test
    @DisplayName(
            "FC-12: Concurrency Guardrail — 10 concurrent balance debits by composite key (user_id, asset)"
                    + " prevent overdraft under race condition")
    void fc12_concurrencyGuardrail_preventsOverdraftUnderRaceCondition() {
        UUID balanceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        // Seed balance with exactly 100 USDT available
        seedBalance(balanceId, userId, USDT, new BigDecimal("100.00000000"), BigDecimal.ZERO);

        int totalThreads = 10;
        BigDecimal debitAmount = new BigDecimal("20.00000000"); // 10 * 20 = 200 > 100
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        CompletableFuture<?>[] futures = new CompletableFuture<?>[totalThreads];
        for (int i = 0; i < totalThreads; i++) {
            futures[i] =
                    CompletableFuture.runAsync(
                            () -> {
                                try {
                                    startLatch.await();
                                    // Update by composite key (user_id, asset) testing composite
                                    // index uq_balances_user_asset
                                    int rows =
                                            jdbcTemplate.update(
                                                    "UPDATE balances SET available = available - ?"
                                                            + " WHERE user_id = ? AND asset = ?",
                                                    debitAmount,
                                                    userId,
                                                    USDT);
                                    if (rows > 0) {
                                        successCount.incrementAndGet();
                                    }
                                } catch (DataAccessException e) {
                                    failureCount.incrementAndGet();
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    failureCount.incrementAndGet();
                                }
                            });
        }

        startLatch.countDown();
        CompletableFuture.allOf(futures).join();

        assertThat(successCount.get()).isEqualTo(5);
        assertThat(failureCount.get()).isEqualTo(5);

        BigDecimal finalBalance =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(finalBalance).isEqualByComparingTo("0.00000000");
    }

    @Test
    @DisplayName(
            "FC-13: Concurrency Guardrail — Thread-bound concurrent multi-asset balance updates with"
                    + " deterministic asset ordering (BTC before USDT) execute with zero deadlocks")
    void fc13_concurrentMultiAssetBalanceUpdates_deterministicLockOrderingPreventsDeadlock() {
        UUID userId = UUID.randomUUID();
        seedBalance(UUID.randomUUID(), userId, BTC, new BigDecimal("10.00000000"), BigDecimal.ZERO);
        seedBalance(
                UUID.randomUUID(), userId, USDT, new BigDecimal("10000.00000000"), BigDecimal.ZERO);

        int concurrentTrades = 8;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger successCounter = new AtomicInteger(0);

        CompletableFuture<?>[] trades = new CompletableFuture<?>[concurrentTrades];
        for (int i = 0; i < concurrentTrades; i++) {
            trades[i] =
                    CompletableFuture.runAsync(
                            () -> {
                                try {
                                    latch.await();
                                    // Execute within a thread-bound Spring transaction on a
                                    // dedicated Connection
                                    TransactionTemplate txTemplate =
                                            new TransactionTemplate(transactionManager);
                                    txTemplate.execute(
                                            status -> {
                                                // Deterministic lock acquisition order: BTC ('B')
                                                // before USDT ('U')
                                                jdbcTemplate.queryForObject(
                                                        "SELECT available FROM balances WHERE user_id = ? AND"
                                                                + " asset = 'BTC' FOR UPDATE",
                                                        BigDecimal.class,
                                                        userId);
                                                jdbcTemplate.queryForObject(
                                                        "SELECT available FROM balances WHERE user_id = ? AND"
                                                                + " asset = 'USDT' FOR UPDATE",
                                                        BigDecimal.class,
                                                        userId);
                                                jdbcTemplate.update(
                                                        "UPDATE balances SET available = available - 0.1 WHERE"
                                                                + " user_id = ? AND asset = 'BTC'",
                                                        userId);
                                                seedLedgerEntry(
                                                        new LedgerEntryFixture(
                                                                UUID.randomUUID(),
                                                                userId,
                                                                BTC,
                                                                "TRADE_DEBIT",
                                                                new BigDecimal("0.10000000"),
                                                                "DEBIT",
                                                                new BigDecimal("9.90000000"),
                                                                BigDecimal.ZERO,
                                                                "TRADE",
                                                                "trd-" + UUID.randomUUID()));
                                                jdbcTemplate.update(
                                                        "UPDATE balances SET available = available + 100 WHERE"
                                                                + " user_id = ? AND asset = 'USDT'",
                                                        userId);
                                                seedLedgerEntry(
                                                        new LedgerEntryFixture(
                                                                UUID.randomUUID(),
                                                                userId,
                                                                USDT,
                                                                "TRADE_CREDIT",
                                                                new BigDecimal("100.00000000"),
                                                                "CREDIT",
                                                                new BigDecimal("10100.00000000"),
                                                                BigDecimal.ZERO,
                                                                "TRADE",
                                                                "trd-" + UUID.randomUUID()));
                                                return null;
                                            });
                                    successCounter.incrementAndGet();
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(e);
                                }
                            });
        }

        latch.countDown();
        CompletableFuture.allOf(trades).join();

        assertThat(successCounter.get()).isEqualTo(concurrentTrades);

        BigDecimal finalBtc =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = 'BTC'",
                        BigDecimal.class,
                        userId);
        assertThat(finalBtc).isEqualByComparingTo("9.20000000"); // 10 - 8 * 0.1

        BigDecimal finalUsdt =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = 'USDT'",
                        BigDecimal.class,
                        userId);
        assertThat(finalUsdt).isEqualByComparingTo("10800.00000000"); // 10000 + 8 * 100

        Integer ledgerCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE user_id = ?",
                        Integer.class,
                        userId);
        assertThat(ledgerCount).isEqualTo(concurrentTrades * 2);
    }

    @Test
    @DisplayName(
            "FC-14: PostgreSQL strictly rejects duplicate non-null tx_hash across transactions")
    void fc14_rejectsDuplicateTxHash() {
        UUID user1 = UUID.randomUUID();
        UUID user2 = UUID.randomUUID();
        String txHash = "0xduplicate-blockchain-tx-hash-12345";

        // First transaction with txHash succeeds
        jdbcTemplate.update(
                "INSERT INTO transactions (id, user_id, type, asset, amount, fee, status, tx_hash) "
                        + "VALUES (?, ?, 'DEPOSIT', 'USDT', 100, 0, 'COMPLETED', ?)",
                UUID.randomUUID(),
                user1,
                txHash);

        // Second transaction with identical txHash MUST fail via uq_transactions_tx_hash
        assertThatThrownBy(
                        () ->
                                jdbcTemplate.update(
                                        "INSERT INTO transactions (id, user_id, type, asset, amount, fee, status, tx_hash) "
                                                + "VALUES (?, ?, 'DEPOSIT', 'USDT', 200, 0, 'COMPLETED', ?)",
                                        UUID.randomUUID(),
                                        user2,
                                        txHash))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_transactions_tx_hash");
    }
}
