package com.cryptoexchange.wallet.repository;

import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.Transaction;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Data access repository for balances, append-only financial ledger entries, and user transactions.
 * Uses atomic SQL constructs to guarantee race-condition-free financial operations.
 */
@Repository
public class WalletRepository {

    private static final String UPSERT_BALANCE_SQL =
            """
            INSERT INTO balances (id, user_id, asset, available, locked, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, 0, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (user_id, asset)
            DO UPDATE SET
                available = balances.available + EXCLUDED.available,
                version = balances.version + 1,
                updated_at = CURRENT_TIMESTAMP
            RETURNING id, user_id, asset, available, locked, version, created_at, updated_at
            """;

    private static final String FIND_BALANCE_SQL =
            """
            SELECT id, user_id, asset, available, locked, version, created_at, updated_at
            FROM balances
            WHERE user_id = ? AND asset = ?
            """;

    private static final String INSERT_LEDGER_ENTRY_SQL =
            """
            INSERT INTO ledger_entries (
                id, user_id, asset, entry_type, amount, direction,
                balance_after, locked_after, source_type, source_id, description, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_TRANSACTION_SQL =
            """
            INSERT INTO transactions (
                id, user_id, type, asset, amount, fee, status, tx_hash, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String FIND_COMPLETED_TRANSACTION_BY_TX_HASH_SQL =
            """
            SELECT id, user_id, type, asset, amount, fee, status, tx_hash, created_at, updated_at
            FROM transactions
            WHERE user_id = ? AND tx_hash = ? AND status = 'COMPLETED'
            LIMIT 1
            """;

    private static final RowMapper<Balance> BALANCE_ROW_MAPPER = WalletRepository::mapBalanceRow;
    private static final RowMapper<Transaction> TRANSACTION_ROW_MAPPER =
            WalletRepository::mapTransactionRow;

    private final JdbcTemplate jdbcTemplate;

    public WalletRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Atomically creates or increments a user's asset balance using PostgreSQL native ON CONFLICT
     * upsert.
     *
     * @param id default balance ID if a new balance row is inserted (UUID v7)
     * @param userId owner user identifier
     * @param asset asset currency code
     * @param amount amount to add to available balance
     * @return updated Balance snapshot returned directly from the atomic operation
     */
    public Balance upsertBalance(UUID id, UUID userId, String asset, BigDecimal amount) {
        return jdbcTemplate.queryForObject(
                UPSERT_BALANCE_SQL, BALANCE_ROW_MAPPER, id, userId, asset, amount);
    }

    /**
     * Retrieves the current balance for a user and asset, if present.
     *
     * @param userId owner user identifier
     * @param asset asset currency code
     * @return Optional containing the Balance if found, or empty
     */
    public Optional<Balance> findBalance(UUID userId, String asset) {
        try {
            Balance balance =
                    jdbcTemplate.queryForObject(
                            FIND_BALANCE_SQL, BALANCE_ROW_MAPPER, userId, asset);
            return Optional.ofNullable(balance);
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }

    /**
     * Appends an immutable financial entry into the ledger journal.
     *
     * @param entry ledger entry record
     */
    public void insertLedgerEntry(LedgerEntry entry) {
        jdbcTemplate.update(
                INSERT_LEDGER_ENTRY_SQL,
                entry.id(),
                entry.userId(),
                entry.asset(),
                entry.entryType(),
                entry.amount(),
                entry.direction(),
                entry.balanceAfter(),
                entry.lockedAfter(),
                entry.sourceType(),
                entry.sourceId(),
                entry.description(),
                Timestamp.from(entry.createdAt()));
    }

    /**
     * Records a new user-facing transaction.
     *
     * @param transaction transaction entity record
     */
    public void insertTransaction(Transaction transaction) {
        jdbcTemplate.update(
                INSERT_TRANSACTION_SQL,
                transaction.id(),
                transaction.userId(),
                transaction.type(),
                transaction.asset(),
                transaction.amount(),
                transaction.fee(),
                transaction.status(),
                transaction.txHash(),
                Timestamp.from(transaction.createdAt()),
                Timestamp.from(transaction.updatedAt()));
    }

    /**
     * Finds an existing completed transaction by user ID and external txHash for idempotency.
     *
     * @param userId owner user identifier
     * @param txHash external transaction hash or client idempotency reference
     * @return Optional containing Transaction if found, or empty
     */
    public Optional<Transaction> findCompletedTransactionByTxHash(UUID userId, String txHash) {
        List<Transaction> transactions =
                jdbcTemplate.query(
                        FIND_COMPLETED_TRANSACTION_BY_TX_HASH_SQL,
                        TRANSACTION_ROW_MAPPER,
                        userId,
                        txHash);
        return transactions.isEmpty() ? Optional.empty() : Optional.of(transactions.getFirst());
    }

    private static Balance mapBalanceRow(ResultSet rs, int rowNum) throws SQLException {
        return new Balance(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("asset"),
                rs.getBigDecimal("available"),
                rs.getBigDecimal("locked"),
                rs.getLong("version"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")));
    }

    private static Transaction mapTransactionRow(ResultSet rs, int rowNum) throws SQLException {
        return new Transaction(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("type"),
                rs.getString("asset"),
                rs.getBigDecimal("amount"),
                rs.getBigDecimal("fee"),
                rs.getString("status"),
                rs.getString("tx_hash"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
