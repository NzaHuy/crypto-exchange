package com.cryptoexchange.wallet.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

@ExtendWith(MockitoExtension.class)
class WalletRepositoryTest {

    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private ResultSet resultSet;

    private WalletRepository repository;

    @BeforeEach
    void setUp() {
        repository = new WalletRepository(jdbcTemplate);
    }

    @Test
    @DisplayName("upsertBalance should execute queryForObject and map row")
    @SuppressWarnings("unchecked")
    void upsertBalance_executesQuery() throws SQLException {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String asset = "USDT";
        BigDecimal amount = new BigDecimal("100");
        Instant now = Instant.now();

        Balance expected = new Balance(id, userId, asset, amount, BigDecimal.ZERO, 0L, now, now);

        when(jdbcTemplate.queryForObject(
                        anyString(),
                        any(RowMapper.class),
                        eq(id),
                        eq(userId),
                        eq(asset),
                        eq(amount)))
                .thenReturn(expected);

        Balance result = repository.upsertBalance(id, userId, asset, amount);

        assertThat(result).isEqualTo(expected);
    }

    @Test
    @DisplayName("findBalance should return balance when present")
    @SuppressWarnings("unchecked")
    void findBalance_present_returnsOptional() {
        UUID userId = UUID.randomUUID();
        Balance expected =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "BTC",
                        BigDecimal.TEN,
                        BigDecimal.ZERO,
                        0L,
                        Instant.now(),
                        Instant.now());

        when(jdbcTemplate.queryForObject(anyString(), any(RowMapper.class), eq(userId), eq("BTC")))
                .thenReturn(expected);

        Optional<Balance> result = repository.findBalance(userId, "BTC");

        assertThat(result).contains(expected);
    }

    @Test
    @DisplayName("findBalance should return empty Optional when not found")
    @SuppressWarnings("unchecked")
    void findBalance_notFound_returnsEmpty() {
        UUID userId = UUID.randomUUID();
        when(jdbcTemplate.queryForObject(anyString(), any(RowMapper.class), eq(userId), eq("SOL")))
                .thenThrow(new EmptyResultDataAccessException(1));

        Optional<Balance> result = repository.findBalance(userId, "SOL");

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("insertLedgerEntry should call jdbcTemplate.update with valid params")
    void insertLedgerEntry_callsUpdate() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();

        LedgerEntry entry =
                new LedgerEntry(
                        id,
                        userId,
                        "USDT",
                        LedgerEntryType.DEPOSIT,
                        new BigDecimal("500"),
                        LedgerDirection.CREDIT,
                        new BigDecimal("500"),
                        BigDecimal.ZERO,
                        LedgerSourceType.TRANSACTION,
                        "tx-123",
                        "Test description",
                        now);

        repository.insertLedgerEntry(entry);

        verify(jdbcTemplate)
                .update(
                        anyString(),
                        eq(id),
                        eq(userId),
                        eq("USDT"),
                        eq("DEPOSIT"),
                        eq(new BigDecimal("500")),
                        eq("CREDIT"),
                        eq(new BigDecimal("500")),
                        eq(BigDecimal.ZERO),
                        eq("TRANSACTION"),
                        eq("tx-123"),
                        eq("Test description"),
                        eq(Timestamp.from(now)));
    }

    @Test
    @DisplayName("insertTransaction should call jdbcTemplate.update with valid params")
    void insertTransaction_callsUpdate() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();

        Transaction transaction =
                new Transaction(
                        id,
                        userId,
                        TransactionType.DEPOSIT,
                        "ETH",
                        new BigDecimal("2.5"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        "tx-eth-1",
                        now,
                        now);

        repository.insertTransaction(transaction);

        verify(jdbcTemplate)
                .update(
                        anyString(),
                        eq(id),
                        eq(userId),
                        eq("DEPOSIT"),
                        eq("ETH"),
                        eq(new BigDecimal("2.5")),
                        eq(BigDecimal.ZERO),
                        eq("COMPLETED"),
                        eq("tx-eth-1"),
                        isNull(),
                        eq(Timestamp.from(now)),
                        eq(Timestamp.from(now)));
    }

    @Test
    @DisplayName("findCompletedTransactionByTxHash should return transaction if found")
    @SuppressWarnings("unchecked")
    void findCompletedTransactionByTxHash_found() {
        UUID userId = UUID.randomUUID();
        String txHash = "tx-hash-unique";
        Transaction tx =
                new Transaction(
                        UUID.randomUUID(),
                        userId,
                        TransactionType.DEPOSIT,
                        "USDT",
                        new BigDecimal("100"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        txHash,
                        Instant.now(),
                        Instant.now());

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(txHash)))
                .thenReturn(List.of(tx));

        Optional<Transaction> result = repository.findCompletedTransactionByTxHash(txHash);

        assertThat(result).contains(tx);
    }

    @Test
    @DisplayName("findCompletedTransactionByTxHash should return empty Optional if not found")
    @SuppressWarnings("unchecked")
    void findCompletedTransactionByTxHash_empty() {
        String txHash = "non-existent";

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(txHash)))
                .thenReturn(List.of());

        Optional<Transaction> result = repository.findCompletedTransactionByTxHash(txHash);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Should correctly map Balance and Transaction rows from ResultSet")
    @SuppressWarnings("unchecked")
    void rowMappers_mapCorrectly() throws SQLException {
        UUID balanceId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Timestamp ts = Timestamp.from(Instant.now());

        // Capture the RowMapper from queryForObject call
        repository.findBalance(userId, "USDT");
        ArgumentCaptor<RowMapper<Balance>> balanceCaptor = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbcTemplate)
                .queryForObject(anyString(), balanceCaptor.capture(), eq(userId), eq("USDT"));

        when(resultSet.getObject("id", UUID.class)).thenReturn(balanceId);
        when(resultSet.getObject("user_id", UUID.class)).thenReturn(userId);
        when(resultSet.getString("asset")).thenReturn("USDT");
        when(resultSet.getBigDecimal("available")).thenReturn(new BigDecimal("100.00000000"));
        when(resultSet.getBigDecimal("locked")).thenReturn(BigDecimal.ZERO);
        when(resultSet.getLong("version")).thenReturn(1L);
        when(resultSet.getTimestamp("created_at")).thenReturn(ts);
        when(resultSet.getTimestamp("updated_at")).thenReturn(ts);

        Balance balance = balanceCaptor.getValue().mapRow(resultSet, 1);
        assertThat(balance).isNotNull();
        assertThat(balance.id()).isEqualTo(balanceId);
        assertThat(balance.available()).isEqualByComparingTo("100.00000000");

        // Now test transaction row mapper
        repository.findCompletedTransactionByTxHash("hash-1");
        ArgumentCaptor<RowMapper<Transaction>> txCaptor = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbcTemplate).query(anyString(), txCaptor.capture(), eq("hash-1"));

        UUID txId = UUID.randomUUID();
        when(resultSet.getObject("id", UUID.class)).thenReturn(txId);
        when(resultSet.getString("type")).thenReturn("DEPOSIT");
        when(resultSet.getString("status")).thenReturn("COMPLETED");
        when(resultSet.getString("tx_hash")).thenReturn("hash-1");
        when(resultSet.getBigDecimal("amount")).thenReturn(new BigDecimal("100.00000000"));
        when(resultSet.getBigDecimal("fee")).thenReturn(BigDecimal.ZERO);

        Transaction transaction = txCaptor.getValue().mapRow(resultSet, 1);
        assertThat(transaction).isNotNull();
        assertThat(transaction.id()).isEqualTo(txId);
        assertThat(transaction.type()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(transaction.status()).isEqualTo(TransactionStatus.COMPLETED);
    }

    @Test
    @DisplayName("findNonZeroBalances should return matching balances ordered by asset ascending")
    @SuppressWarnings("unchecked")
    void findNonZeroBalances_returnsMatchingBalances() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        Balance btcBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "BTC",
                        new BigDecimal("0.50000000"),
                        BigDecimal.ZERO,
                        0L,
                        now,
                        now);
        Balance usdtBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        0L,
                        now,
                        now);

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(userId)))
                .thenReturn(List.of(btcBalance, usdtBalance));

        List<Balance> result = repository.findNonZeroBalances(userId);

        assertThat(result).containsExactly(btcBalance, usdtBalance);
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), eq(userId));
    }

    @Test
    @DisplayName("findNonZeroBalances should return empty list when no non-zero balances found")
    @SuppressWarnings("unchecked")
    void findNonZeroBalances_returnsEmptyList() {
        UUID userId = UUID.randomUUID();

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(userId)))
                .thenReturn(List.of());

        List<Balance> result = repository.findNonZeroBalances(userId);

        assertThat(result).isEmpty();
        verify(jdbcTemplate).query(anyString(), any(RowMapper.class), eq(userId));
    }

    @Test
    @DisplayName(
            "findTransactions should build correct SQL and params for first page without filters")
    @SuppressWarnings("unchecked")
    void findTransactions_firstPageNoFilters() {
        UUID userId = UUID.randomUUID();
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());

        List<Transaction> result = repository.findTransactions(userId, null, null, null, 51);

        assertThat(result).isEmpty();
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> paramsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate)
                .query(sqlCaptor.capture(), any(RowMapper.class), paramsCaptor.capture());

        assertThat(sqlCaptor.getValue())
                .contains("WHERE user_id = ?")
                .doesNotContain("created_at <")
                .doesNotContain("type =")
                .doesNotContain("asset =")
                .contains("ORDER BY created_at DESC, id DESC LIMIT ?");
        assertThat(paramsCaptor.getValue()).containsExactly(userId, 51);
    }

    @Test
    @DisplayName(
            "findTransactions should build composite cursor clause when timestamp and id are present")
    @SuppressWarnings("unchecked")
    void findTransactions_withCompositeCursorAndFilters() {
        UUID userId = UUID.randomUUID();
        Instant cursorTs = Instant.now();
        UUID cursorId = UUID.randomUUID();
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());

        List<Transaction> result =
                repository.findTransactions(
                        userId,
                        new DecodedCursor(cursorTs, cursorId),
                        TransactionType.DEPOSIT,
                        "BTC",
                        21);

        assertThat(result).isEmpty();
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> paramsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate)
                .query(sqlCaptor.capture(), any(RowMapper.class), paramsCaptor.capture());

        assertThat(sqlCaptor.getValue())
                .contains("WHERE user_id = ?")
                .contains("AND ((created_at < ?) OR (created_at = ? AND id < ?))")
                .contains("AND type = ?")
                .contains("AND asset = ?")
                .contains("ORDER BY created_at DESC, id DESC LIMIT ?");
        assertThat(paramsCaptor.getValue())
                .containsExactly(
                        userId,
                        Timestamp.from(cursorTs),
                        Timestamp.from(cursorTs),
                        cursorId,
                        "DEPOSIT",
                        "BTC",
                        21);
    }

    @Test
    @DisplayName("findTransactions should build timestamp-only clause when cursorId is null")
    @SuppressWarnings("unchecked")
    void findTransactions_withTimestampOnlyCursor() {
        UUID userId = UUID.randomUUID();
        Instant cursorTs = Instant.now();
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());

        List<Transaction> result =
                repository.findTransactions(
                        userId, new DecodedCursor(cursorTs, null), null, null, 11);

        assertThat(result).isEmpty();
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> paramsCaptor = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate)
                .query(sqlCaptor.capture(), any(RowMapper.class), paramsCaptor.capture());

        assertThat(sqlCaptor.getValue())
                .contains("WHERE user_id = ?")
                .contains("AND created_at < ?")
                .doesNotContain("created_at = ? AND id < ?")
                .contains("ORDER BY created_at DESC, id DESC LIMIT ?");
        assertThat(paramsCaptor.getValue()).containsExactly(userId, Timestamp.from(cursorTs), 11);
    }

    @Test
    @DisplayName("debitAvailableBalance should return updated balance when row is debited")
    @SuppressWarnings("unchecked")
    void debitAvailableBalance_success() {
        UUID userId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("25.00000000");
        Balance updated =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("75.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(amount),
                        eq(userId),
                        eq("USDT"),
                        eq(amount)))
                .thenReturn(List.of(updated));

        Optional<Balance> result = repository.debitAvailableBalance(userId, "USDT", amount);

        assertThat(result).contains(updated);
    }

    @Test
    @DisplayName("debitAvailableBalance should return empty Optional when no row is updated")
    @SuppressWarnings("unchecked")
    void debitAvailableBalance_insufficientOrMissing() {
        UUID userId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("200.00000000");

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(amount),
                        eq(userId),
                        eq("USDT"),
                        eq(amount)))
                .thenReturn(List.of());

        Optional<Balance> result = repository.debitAvailableBalance(userId, "USDT", amount);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findTransactionByUserIdAndIdempotencyKey should return transaction if found")
    @SuppressWarnings("unchecked")
    void findTransactionByUserIdAndIdempotencyKey_found() {
        UUID userId = UUID.randomUUID();
        String key = "idem-123";
        Transaction tx =
                new Transaction(
                        UUID.randomUUID(),
                        userId,
                        TransactionType.WITHDRAWAL,
                        "USDT",
                        new BigDecimal("50"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        null,
                        key,
                        Instant.now(),
                        Instant.now());

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(userId), eq(key)))
                .thenReturn(List.of(tx));

        Optional<Transaction> result =
                repository.findTransactionByUserIdAndIdempotencyKey(userId, key);

        assertThat(result).contains(tx);
    }

    @Test
    @DisplayName(
            "findTransactionByUserIdAndIdempotencyKey should return empty Optional if not found")
    @SuppressWarnings("unchecked")
    void findTransactionByUserIdAndIdempotencyKey_empty() {
        UUID userId = UUID.randomUUID();
        String key = "missing-key";

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(userId), eq(key)))
                .thenReturn(List.of());

        Optional<Transaction> result =
                repository.findTransactionByUserIdAndIdempotencyKey(userId, key);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("reserveBalanceOptimistic should return updated balance when version matches")
    @SuppressWarnings("unchecked")
    void reserveBalanceOptimistic_versionMatches_returnsUpdatedBalance() {
        UUID userId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("250.00000000");
        Balance updated =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("750.00000000"),
                        new BigDecimal("250.00000000"),
                        4L,
                        Instant.now(),
                        Instant.now());

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(amount),
                        eq(amount),
                        eq(userId),
                        eq("USDT"),
                        eq(3L),
                        eq(amount)))
                .thenReturn(List.of(updated));

        Optional<Balance> result = repository.reserveBalanceOptimistic(userId, "USDT", amount, 3L);

        assertThat(result).contains(updated);
    }

    @Test
    @DisplayName("reserveBalanceOptimistic should return empty Optional on version conflict")
    @SuppressWarnings("unchecked")
    void reserveBalanceOptimistic_versionConflict_returnsEmpty() {
        UUID userId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("250.00000000");

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(amount),
                        eq(amount),
                        eq(userId),
                        eq("USDT"),
                        eq(3L),
                        eq(amount)))
                .thenReturn(List.of());

        Optional<Balance> result = repository.reserveBalanceOptimistic(userId, "USDT", amount, 3L);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findHoldPlaceByOrderId should return HOLD_PLACE ledger entry when present")
    @SuppressWarnings("unchecked")
    void findHoldPlaceByOrderId_present_returnsEntry() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        LedgerEntry entry =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_PLACE,
                        new BigDecimal("100.00000000"),
                        LedgerDirection.DEBIT,
                        new BigDecimal("900.00000000"),
                        new BigDecimal("100.00000000"),
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds reserved",
                        Instant.now());

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq("ORDER"),
                        eq(orderId.toString()),
                        eq("HOLD_PLACE")))
                .thenReturn(List.of(entry));

        Optional<LedgerEntry> result = repository.findHoldPlaceByOrderId(orderId);

        assertThat(result).contains(entry);
    }

    @Test
    @DisplayName("findHoldPlaceByOrderId should return empty Optional when absent")
    @SuppressWarnings("unchecked")
    void findHoldPlaceByOrderId_absent_returnsEmpty() {
        UUID orderId = UUID.randomUUID();
        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq("ORDER"),
                        eq(orderId.toString()),
                        eq("HOLD_PLACE")))
                .thenReturn(List.of());

        Optional<LedgerEntry> result = repository.findHoldPlaceByOrderId(orderId);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("releaseBalanceOptimistic should return updated balance when version matches")
    @SuppressWarnings("unchecked")
    void releaseBalanceOptimistic_versionMatches_returnsUpdatedBalance() {
        UUID userId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("250.00000000");
        Balance updated =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        5L,
                        Instant.now(),
                        Instant.now());

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(amount),
                        eq(amount),
                        eq(userId),
                        eq("USDT"),
                        eq(4L),
                        eq(amount)))
                .thenReturn(List.of(updated));

        Optional<Balance> result = repository.releaseBalanceOptimistic(userId, "USDT", amount, 4L);

        assertThat(result).contains(updated);
    }

    @Test
    @DisplayName("releaseBalanceOptimistic should return empty Optional on version conflict")
    @SuppressWarnings("unchecked")
    void releaseBalanceOptimistic_versionConflict_returnsEmpty() {
        UUID userId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("250.00000000");

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq(amount),
                        eq(amount),
                        eq(userId),
                        eq("USDT"),
                        eq(4L),
                        eq(amount)))
                .thenReturn(List.of());

        Optional<Balance> result = repository.releaseBalanceOptimistic(userId, "USDT", amount, 4L);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("findHoldReleaseByOrderId should return HOLD_RELEASE ledger entry when present")
    @SuppressWarnings("unchecked")
    void findHoldReleaseByOrderId_present_returnsEntry() {
        UUID orderId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        LedgerEntry entry =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_RELEASE,
                        new BigDecimal("100.00000000"),
                        LedgerDirection.CREDIT,
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds released",
                        Instant.now());

        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq("ORDER"),
                        eq(orderId.toString()),
                        eq("HOLD_RELEASE")))
                .thenReturn(List.of(entry));

        Optional<LedgerEntry> result = repository.findHoldReleaseByOrderId(orderId);

        assertThat(result).contains(entry);
    }

    @Test
    @DisplayName("findHoldReleaseByOrderId should return empty Optional when absent")
    @SuppressWarnings("unchecked")
    void findHoldReleaseByOrderId_absent_returnsEmpty() {
        UUID orderId = UUID.randomUUID();
        when(jdbcTemplate.query(
                        anyString(),
                        any(RowMapper.class),
                        eq("ORDER"),
                        eq(orderId.toString()),
                        eq("HOLD_RELEASE")))
                .thenReturn(List.of());

        Optional<LedgerEntry> result = repository.findHoldReleaseByOrderId(orderId);

        assertThat(result).isEmpty();
    }

    @Test
    void claimsEachSettlementEventOnce() {
        UUID eventId = UUID.randomUUID();
        when(jdbcTemplate.update(
                        contains("ON CONFLICT DO NOTHING"),
                        eq(eventId.toString()),
                        eq("wallet-settlement")))
                .thenReturn(1, 0);

        assertThat(repository.claimEvent(eventId, "wallet-settlement")).isTrue();
        assertThat(repository.claimEvent(eventId, "wallet-settlement")).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void locksAccountsInAscendingBalanceIdOrder() {
        BalanceAccount buyer = new BalanceAccount(UUID.randomUUID(), "USDT");
        BalanceAccount seller = new BalanceAccount(UUID.randomUUID(), "BTC");
        when(jdbcTemplate.query(
                        contains("ORDER BY id FOR UPDATE"),
                        any(RowMapper.class),
                        eq(buyer.userId()),
                        eq(buyer.asset()),
                        eq(seller.userId()),
                        eq(seller.asset())))
                .thenReturn(List.of());

        assertThat(repository.lockBalances(List.of(buyer, seller))).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void roundTripsSettlementProgressIncludingPendingQuantity() throws SQLException {
        UUID orderId = UUID.randomUUID();
        BigDecimal target = new BigDecimal("2.00000000");
        OrderSettlement expected = new OrderSettlement(BigDecimal.ONE, BigDecimal.TEN, target);
        when(resultSet.getBigDecimal("filled_quantity")).thenReturn(expected.filledQuantity());
        when(resultSet.getBigDecimal("hold_debited")).thenReturn(expected.holdDebited());
        when(resultSet.getBigDecimal("terminal_quantity")).thenReturn(target);
        when(jdbcTemplate.query(
                        contains("FROM order_settlements WHERE order_id = ?"),
                        any(RowMapper.class),
                        eq(orderId)))
                .thenAnswer(
                        invocation -> {
                            RowMapper<OrderSettlement> mapper = invocation.getArgument(1);
                            return List.of(mapper.mapRow(resultSet, 0));
                        });

        repository.saveOrderSettlement(orderId, expected);

        verify(jdbcTemplate)
                .update(
                        contains("ON CONFLICT (order_id) DO UPDATE"),
                        eq(orderId),
                        eq(BigDecimal.ONE),
                        eq(BigDecimal.TEN),
                        eq(target),
                        eq(false));
        assertThat(repository.findOrderSettlement(orderId)).contains(expected);
    }

    @Test
    @SuppressWarnings("unchecked")
    void postsAvailableAndLockedChangesAndReturnsNewSnapshot() {
        UUID id = UUID.randomUUID();
        BalanceAccount account = new BalanceAccount(UUID.randomUUID(), "USDT");
        Instant now = Instant.now();
        BigDecimal debit = BigDecimal.TEN.negate();
        Balance updated =
                new Balance(
                        id,
                        account.userId(),
                        account.asset(),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        1,
                        now,
                        now);
        when(jdbcTemplate.queryForObject(
                        contains("version = version + 1"),
                        any(RowMapper.class),
                        eq(BigDecimal.ZERO),
                        eq(debit),
                        eq(id)))
                .thenReturn(updated);

        repository.ensureBalance(id, account);
        assertThat(repository.adjustLockedAccount(id, BigDecimal.ZERO, debit)).isEqualTo(updated);
        verify(jdbcTemplate)
                .update(
                        contains("ON CONFLICT (user_id, asset) DO NOTHING"),
                        eq(id),
                        eq(account.userId()),
                        eq(account.asset()));
    }
}
