package com.cryptoexchange.wallet.repository;

import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.BalanceAccount;
import com.cryptoexchange.wallet.domain.LedgerDirection;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.LedgerEntryType;
import com.cryptoexchange.wallet.domain.LedgerSourceType;
import com.cryptoexchange.wallet.domain.OrderSettlement;
import com.cryptoexchange.wallet.domain.Transaction;
import com.cryptoexchange.wallet.domain.TransactionStatus;
import com.cryptoexchange.wallet.domain.TransactionType;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Data access repository managing balances, append-only financial ledger entries, and user
 * transactions via atomic PostgreSQL queries.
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

    private static final String DEBIT_AVAILABLE_BALANCE_SQL =
            """
            UPDATE balances
            SET available = available - ?,
                version = version + 1,
                updated_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND asset = ? AND available >= ?
            RETURNING id, user_id, asset, available, locked, version, created_at, updated_at
            """;

    private static final String RESERVE_BALANCE_OPTIMISTIC_SQL =
            """
            UPDATE balances
            SET available = available - ?,
                locked = locked + ?,
                version = version + 1,
                updated_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND asset = ? AND version = ? AND available >= ?
            RETURNING id, user_id, asset, available, locked, version, created_at, updated_at
            """;

    private static final String RELEASE_BALANCE_OPTIMISTIC_SQL =
            """
            UPDATE balances
            SET available = available + ?,
                locked = locked - ?,
                version = version + 1,
                updated_at = CURRENT_TIMESTAMP
            WHERE user_id = ? AND asset = ? AND version = ? AND locked >= ?
            RETURNING id, user_id, asset, available, locked, version, created_at, updated_at
            """;

    private static final String FIND_ORDER_HOLD_BY_TYPE_SQL =
            """
            SELECT id, user_id, asset, entry_type, amount, direction,
                   balance_after, locked_after, source_type, source_id, description, created_at
            FROM ledger_entries
            WHERE source_type = ? AND source_id = ? AND entry_type = ?
            LIMIT 1
            """;

    private static final String FIND_BALANCE_SQL =
            """
            SELECT id, user_id, asset, available, locked, version, created_at, updated_at
            FROM balances
            WHERE user_id = ? AND asset = ?
            """;

    private static final String FIND_NON_ZERO_BALANCES_SQL =
            """
            SELECT id, user_id, asset, available, locked, version, created_at, updated_at
            FROM balances
            WHERE user_id = ? AND (available > 0 OR locked > 0)
            ORDER BY asset ASC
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
                id, user_id, type, asset, amount, fee, status, tx_hash, idempotency_key,
                created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String FIND_COMPLETED_TRANSACTION_BY_TX_HASH_SQL =
            """
            SELECT id, user_id, type, asset, amount, fee, status, tx_hash, idempotency_key,
                created_at, updated_at
            FROM transactions
            WHERE tx_hash = ? AND status = 'COMPLETED'
            LIMIT 1
            """;

    private static final String FIND_TRANSACTION_BY_IDEMPOTENCY_KEY_SQL =
            """
            SELECT id, user_id, type, asset, amount, fee, status, tx_hash, idempotency_key,
                created_at, updated_at
            FROM transactions
            WHERE user_id = ? AND idempotency_key = ?
            LIMIT 1
            """;

    private static final RowMapper<Balance> BALANCE_ROW_MAPPER = WalletRepository::mapBalanceRow;
    private static final RowMapper<LedgerEntry> LEDGER_ENTRY_ROW_MAPPER =
            WalletRepository::mapLedgerEntryRow;
    private static final RowMapper<Transaction> TRANSACTION_ROW_MAPPER =
            WalletRepository::mapTransactionRow;

    private final JdbcTemplate jdbcTemplate;

    public WalletRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    /**
     * Executes an atomic PostgreSQL native upsert on the balances table.
     *
     * <p>If a row for {@code (user_id, asset)} does not exist, inserts a new row. If it already
     * exists, increments {@code available} by {@code amount} and bumps {@code version}.
     *
     * @param defaultId UUID identifier for the row if newly inserted
     * @param userId user identifier
     * @param asset asset currency code
     * @param amount positive amount to credit
     * @return updated or inserted Balance record
     */
    public Balance upsertBalance(UUID defaultId, UUID userId, String asset, BigDecimal amount) {
        return jdbcTemplate.queryForObject(
                UPSERT_BALANCE_SQL, BALANCE_ROW_MAPPER, defaultId, userId, asset, amount);
    }

    /**
     * Atomically debits {@code amount} from {@code available} balance if and only if a balance row
     * exists and {@code available >= amount}.
     *
     * @param userId user identifier
     * @param asset asset currency code
     * @param amount positive amount to debit
     * @return Optional containing updated Balance if debited, or empty if balance is missing or
     *     insufficient
     */
    public Optional<Balance> debitAvailableBalance(UUID userId, String asset, BigDecimal amount) {
        List<Balance> updated =
                jdbcTemplate.query(
                        DEBIT_AVAILABLE_BALANCE_SQL,
                        BALANCE_ROW_MAPPER,
                        amount,
                        userId,
                        asset,
                        amount);
        return updated.isEmpty() ? Optional.empty() : Optional.of(updated.getFirst());
    }

    /**
     * Atomically reserves {@code amount} from {@code available} into {@code locked} using
     * optimistic locking on {@code version}.
     *
     * @param userId user identifier
     * @param asset asset currency code
     * @param amount positive amount to reserve
     * @param expectedVersion expected optimistic lock version read prior to update
     * @return Optional containing updated Balance if version matched and funds sufficed, or empty
     *     on version conflict or insufficient balance
     */
    public Optional<Balance> reserveBalanceOptimistic(
            UUID userId, String asset, BigDecimal amount, long expectedVersion) {
        List<Balance> updated =
                jdbcTemplate.query(
                        RESERVE_BALANCE_OPTIMISTIC_SQL,
                        BALANCE_ROW_MAPPER,
                        amount,
                        amount,
                        userId,
                        asset,
                        expectedVersion,
                        amount);
        return updated.isEmpty() ? Optional.empty() : Optional.of(updated.getFirst());
    }

    /**
     * Looks up an existing {@code HOLD_PLACE} ledger entry for a given order ID.
     *
     * @param orderId originating order identifier
     * @return Optional containing the existing HOLD_PLACE ledger entry if already reserved
     */
    public Optional<LedgerEntry> findHoldPlaceByOrderId(UUID orderId) {
        return findOrderHoldByType(orderId, LedgerSourceType.ORDER, LedgerEntryType.HOLD_PLACE);
    }

    /**
     * Atomically releases {@code amount} from {@code locked} back into {@code available} using
     * optimistic locking on {@code version}.
     *
     * @param userId user identifier
     * @param asset asset currency code
     * @param amount positive amount to release
     * @param expectedVersion expected optimistic lock version read prior to update
     * @return Optional containing updated Balance if version matched and locked funds sufficed, or
     *     empty on version conflict or insufficient locked balance
     */
    public Optional<Balance> releaseBalanceOptimistic(
            UUID userId, String asset, BigDecimal amount, long expectedVersion) {
        List<Balance> updated =
                jdbcTemplate.query(
                        RELEASE_BALANCE_OPTIMISTIC_SQL,
                        BALANCE_ROW_MAPPER,
                        amount,
                        amount,
                        userId,
                        asset,
                        expectedVersion,
                        amount);
        return updated.isEmpty() ? Optional.empty() : Optional.of(updated.getFirst());
    }

    /**
     * Looks up an existing {@code HOLD_RELEASE} ledger entry for a given order ID.
     *
     * @param orderId originating order identifier
     * @return Optional containing the existing HOLD_RELEASE ledger entry if already released
     */
    public Optional<LedgerEntry> findHoldReleaseByOrderId(UUID orderId) {
        return findOrderHoldByType(orderId, LedgerSourceType.ORDER, LedgerEntryType.HOLD_RELEASE);
    }

    /** Finds the terminal release recorded by the settlement consumer. */
    public Optional<LedgerEntry> findSettlementReleaseByOrderId(UUID orderId) {
        return findOrderHoldByType(
                orderId, LedgerSourceType.ORDER_SETTLEMENT, LedgerEntryType.HOLD_RELEASE);
    }

    private Optional<LedgerEntry> findOrderHoldByType(
            UUID orderId, LedgerSourceType sourceType, LedgerEntryType entryType) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        List<LedgerEntry> entries =
                jdbcTemplate.query(
                        FIND_ORDER_HOLD_BY_TYPE_SQL,
                        LEDGER_ENTRY_ROW_MAPPER,
                        sourceType.name(),
                        orderId.toString(),
                        entryType.name());
        return entries.isEmpty() ? Optional.empty() : Optional.of(entries.getFirst());
    }

    /**
     * Finds balance for a specific user and asset.
     *
     * @param userId user identifier
     * @param asset asset currency code
     * @return Optional containing Balance if present, or empty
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
     * Finds all non-zero balances (where available > 0 or locked > 0) for a given user, ordered
     * alphabetically by asset symbol.
     *
     * @param userId user identifier
     * @return list of non-zero Balance records
     */
    public List<Balance> findNonZeroBalances(UUID userId) {
        return jdbcTemplate.query(FIND_NON_ZERO_BALANCES_SQL, BALANCE_ROW_MAPPER, userId);
    }

    /** Claims an event in the same transaction as the financial mutations. */
    public boolean claimEvent(UUID eventId, String consumerGroup) {
        return jdbcTemplate.update(
                        """
                        INSERT INTO processed_events (event_id, consumer_group) VALUES (?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                        eventId.toString(),
                        consumerGroup)
                == 1;
    }

    /** Creates a receiving account if necessary without changing an existing account. */
    public void ensureBalance(UUID id, BalanceAccount account) {
        jdbcTemplate.update(
                """
                INSERT INTO balances (id, user_id, asset) VALUES (?, ?, ?)
                ON CONFLICT (user_id, asset) DO NOTHING
                """,
                id,
                account.userId(),
                account.asset());
    }

    /** Locks existing accounts in ascending balance ID order before posting any ledger entries. */
    public List<Balance> lockBalances(List<BalanceAccount> accounts) {
        String pairs = String.join(", ", Collections.nCopies(accounts.size(), "(?, ?)"));
        List<Object> parameters = new ArrayList<>();
        for (BalanceAccount account : accounts) {
            parameters.add(account.userId());
            parameters.add(account.asset());
        }
        String sql =
                "SELECT id, user_id, asset, available, locked, version, created_at, updated_at "
                        + "FROM balances WHERE (user_id, asset) IN ("
                        + pairs
                        + ") ORDER BY id FOR UPDATE";
        return jdbcTemplate.query(sql, BALANCE_ROW_MAPPER, parameters.toArray());
    }

    /** Applies a journal movement to a balance already locked by the current transaction. */
    public Balance adjustLockedAccount(UUID id, BigDecimal availableDelta, BigDecimal lockedDelta) {
        return jdbcTemplate.queryForObject(
                """
                UPDATE balances SET available = available + ?, locked = locked + ?,
                    version = version + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                RETURNING id, user_id, asset, available, locked, version, created_at, updated_at
                """,
                BALANCE_ROW_MAPPER,
                availableDelta,
                lockedDelta,
                id);
    }

    /** Reads settlement progress for an order. */
    public Optional<OrderSettlement> findOrderSettlement(UUID orderId) {
        return jdbcTemplate
                .query(
                        """
                        SELECT filled_quantity, hold_debited, terminal_quantity, legacy_termination_pending
                        FROM order_settlements WHERE order_id = ?
                        """,
                        (rs, row) ->
                                new OrderSettlement(
                                        rs.getBigDecimal("filled_quantity"),
                                        rs.getBigDecimal("hold_debited"),
                                        rs.getBigDecimal("terminal_quantity"),
                                        rs.getBoolean("legacy_termination_pending")),
                        orderId)
                .stream()
                .findFirst();
    }

    /** Updates settlement progress while the order's funding account is locked. */
    public void saveOrderSettlement(UUID orderId, OrderSettlement settlement) {
        jdbcTemplate.update(
                """
                INSERT INTO order_settlements
                    (order_id, filled_quantity, hold_debited, terminal_quantity, legacy_termination_pending)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (order_id) DO UPDATE SET filled_quantity = EXCLUDED.filled_quantity,
                    hold_debited = EXCLUDED.hold_debited,
                    terminal_quantity = EXCLUDED.terminal_quantity,
                    legacy_termination_pending = EXCLUDED.legacy_termination_pending
                """,
                orderId,
                settlement.filledQuantity(),
                settlement.holdDebited(),
                settlement.terminalQuantity(),
                settlement.legacyTerminationPending());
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
                entry.entryType().name(),
                entry.amount(),
                entry.direction().name(),
                entry.balanceAfter(),
                entry.lockedAfter(),
                entry.sourceType().name(),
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
                transaction.type().name(),
                transaction.asset(),
                transaction.amount(),
                transaction.fee(),
                transaction.status().name(),
                transaction.txHash(),
                transaction.idempotencyKey(),
                Timestamp.from(transaction.createdAt()),
                Timestamp.from(transaction.updatedAt()));
    }

    /**
     * Finds an existing completed transaction globally by external txHash for idempotency.
     *
     * @param txHash external transaction hash or client idempotency reference
     * @return Optional containing Transaction if found, or empty
     */
    public Optional<Transaction> findCompletedTransactionByTxHash(String txHash) {
        List<Transaction> transactions =
                jdbcTemplate.query(
                        FIND_COMPLETED_TRANSACTION_BY_TX_HASH_SQL, TRANSACTION_ROW_MAPPER, txHash);
        return transactions.isEmpty() ? Optional.empty() : Optional.of(transactions.getFirst());
    }

    /**
     * Finds an existing transaction for a specific user by client idempotency key.
     *
     * @param userId owner user identifier
     * @param idempotencyKey client-supplied idempotency key
     * @return Optional containing Transaction if found, or empty
     */
    public Optional<Transaction> findTransactionByUserIdAndIdempotencyKey(
            UUID userId, String idempotencyKey) {
        List<Transaction> transactions =
                jdbcTemplate.query(
                        FIND_TRANSACTION_BY_IDEMPOTENCY_KEY_SQL,
                        TRANSACTION_ROW_MAPPER,
                        userId,
                        idempotencyKey);
        return transactions.isEmpty() ? Optional.empty() : Optional.of(transactions.getFirst());
    }

    /**
     * Retrieves a page of user transactions ordered by created_at DESC, id DESC with keyset cursor
     * pagination and optional filtering by type and asset.
     *
     * @param userId user identifier
     * @param cursor boundary cursor containing timestamp and optional id, or null if first page
     * @param type optional transaction type filter
     * @param asset optional cryptocurrency asset filter
     * @param limit limit plus one count to determine hasMore
     * @return list of matching transactions up to limit items
     */
    public List<Transaction> findTransactions(
            UUID userId, DecodedCursor cursor, TransactionType type, String asset, int limit) {
        Objects.requireNonNull(userId, "userId must not be null");

        StringBuilder sql =
                new StringBuilder(
                        "SELECT id, user_id, type, asset, amount, fee, status, tx_hash, idempotency_key, created_at, updated_at "
                                + "FROM transactions WHERE user_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(userId);

        if (cursor != null && cursor.timestamp() != null) {
            Timestamp ts = Timestamp.from(cursor.timestamp());
            if (cursor.id() != null) {
                sql.append(" AND ((created_at < ?) OR (created_at = ? AND id < ?))");
                params.add(ts);
                params.add(ts);
                params.add(cursor.id());
            } else {
                sql.append(" AND created_at < ?");
                params.add(ts);
            }
        }

        if (type != null) {
            sql.append(" AND type = ?");
            params.add(type.name());
        }

        if (asset != null && !asset.isBlank()) {
            sql.append(" AND asset = ?");
            params.add(asset.trim());
        }

        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ?");
        params.add(limit);

        return jdbcTemplate.query(sql.toString(), TRANSACTION_ROW_MAPPER, params.toArray());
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
                TransactionType.valueOf(rs.getString("type")),
                rs.getString("asset"),
                rs.getBigDecimal("amount"),
                rs.getBigDecimal("fee"),
                TransactionStatus.valueOf(rs.getString("status")),
                rs.getString("tx_hash"),
                rs.getString("idempotency_key"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")));
    }

    private static LedgerEntry mapLedgerEntryRow(ResultSet rs, int rowNum) throws SQLException {
        return new LedgerEntry(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getString("asset"),
                LedgerEntryType.valueOf(rs.getString("entry_type")),
                rs.getBigDecimal("amount"),
                LedgerDirection.valueOf(rs.getString("direction")),
                rs.getBigDecimal("balance_after"),
                rs.getBigDecimal("locked_after"),
                LedgerSourceType.valueOf(rs.getString("source_type")),
                rs.getString("source_id"),
                rs.getString("description"),
                toInstant(rs.getTimestamp("created_at")));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
