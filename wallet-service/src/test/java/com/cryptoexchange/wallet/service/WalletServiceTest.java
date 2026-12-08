package com.cryptoexchange.wallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.LedgerDirection;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.LedgerEntryType;
import com.cryptoexchange.wallet.domain.LedgerSourceType;
import com.cryptoexchange.wallet.domain.Transaction;
import com.cryptoexchange.wallet.domain.TransactionStatus;
import com.cryptoexchange.wallet.domain.TransactionType;
import com.cryptoexchange.wallet.dto.BalanceResponse;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.DepositResult;
import com.cryptoexchange.wallet.dto.PaginatedTransactionsResponse;
import com.cryptoexchange.wallet.dto.TransactionQueryRequest;
import com.cryptoexchange.wallet.dto.TransactionResponse;
import com.cryptoexchange.wallet.dto.WithdrawRequest;
import com.cryptoexchange.wallet.dto.WithdrawResult;
import com.cryptoexchange.wallet.repository.WalletRepository;
import java.math.BigDecimal;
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

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {

    @Mock private WalletRepository walletRepository;

    private WalletService walletService;

    @BeforeEach
    void setUp() {
        walletService = new WalletService(walletRepository);
    }

    @Test
    @DisplayName(
            "Should successfully process valid deposit and record transaction and ledger entry")
    void deposit_success() {
        UUID userId = UUID.randomUUID();
        DepositRequest request =
                new DepositRequest("USDT", new BigDecimal("10000.00000000"), "tx-hash-123");

        when(walletRepository.findCompletedTransactionByTxHash("tx-hash-123"))
                .thenReturn(Optional.empty());

        Balance balanceSnapshot =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("10000.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.upsertBalance(
                        any(UUID.class),
                        eq(userId),
                        eq("USDT"),
                        eq(new BigDecimal("10000.00000000"))))
                .thenReturn(balanceSnapshot);

        DepositResult result = walletService.deposit(userId, request);

        assertThat(result).isNotNull();
        assertThat(result.newlyCreated()).isTrue();
        TransactionResponse response = result.transaction();
        assertThat(response).isNotNull();
        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.asset()).isEqualTo("USDT");
        assertThat(response.amount()).isEqualByComparingTo("10000.00000000");
        assertThat(response.fee()).isEqualByComparingTo("0.00000000");
        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.txHash()).isEqualTo("tx-hash-123");

        // Verify transaction was inserted
        ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
        verify(walletRepository).insertTransaction(txCaptor.capture());
        Transaction savedTx = txCaptor.getValue();
        assertThat(savedTx.userId()).isEqualTo(userId);
        assertThat(savedTx.type()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(savedTx.amount()).isEqualByComparingTo("10000.00000000");

        // Verify ledger entry was recorded
        ArgumentCaptor<LedgerEntry> ledgerCaptor = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(walletRepository).insertLedgerEntry(ledgerCaptor.capture());
        LedgerEntry savedLedger = ledgerCaptor.getValue();
        assertThat(savedLedger.userId()).isEqualTo(userId);
        assertThat(savedLedger.entryType()).isEqualTo(LedgerEntryType.DEPOSIT);
        assertThat(savedLedger.direction()).isEqualTo(LedgerDirection.CREDIT);
        assertThat(savedLedger.amount()).isEqualByComparingTo("10000.00000000");
        assertThat(savedLedger.balanceAfter()).isEqualByComparingTo("10000.00000000");
        assertThat(savedLedger.lockedAfter()).isEqualByComparingTo("0.00000000");
        assertThat(savedLedger.sourceType()).isEqualTo(LedgerSourceType.TRANSACTION);
        assertThat(savedLedger.sourceId()).isEqualTo(savedTx.id().toString());
    }

    @Test
    @DisplayName("Should preserve null txHash when txHash is omitted in request")
    void deposit_omittedTxHash_preservesNullTxHash() {
        UUID userId = UUID.randomUUID();
        DepositRequest request = new DepositRequest("BTC", new BigDecimal("1.50000000"), null);

        Balance balanceSnapshot =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "BTC",
                        new BigDecimal("1.50000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.upsertBalance(
                        any(UUID.class), eq(userId), eq("BTC"), eq(new BigDecimal("1.50000000"))))
                .thenReturn(balanceSnapshot);

        DepositResult result = walletService.deposit(userId, request);

        assertThat(result.newlyCreated()).isTrue();
        assertThat(result.transaction().txHash()).isNull();
        verify(walletRepository, never()).findCompletedTransactionByTxHash(any());
    }

    @Test
    @DisplayName("Should return existing transaction on idempotent request without double credit")
    void deposit_idempotentReplay_returnsExisting() {
        UUID userId = UUID.randomUUID();
        String txHash = "0xalreadyprocessed";
        DepositRequest request = new DepositRequest("USDT", new BigDecimal("500.00000000"), txHash);

        Transaction existingTx =
                new Transaction(
                        UUID.randomUUID(),
                        userId,
                        TransactionType.DEPOSIT,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        txHash,
                        Instant.now().minusSeconds(60),
                        Instant.now().minusSeconds(60));

        when(walletRepository.findCompletedTransactionByTxHash(txHash))
                .thenReturn(Optional.of(existingTx));

        DepositResult result = walletService.deposit(userId, request);

        assertThat(result.newlyCreated()).isFalse();
        TransactionResponse response = result.transaction();
        assertThat(response.id()).isEqualTo(existingTx.id());
        assertThat(response.txHash()).isEqualTo(txHash);
        verify(walletRepository, never()).insertTransaction(any());
        verify(walletRepository, never()).upsertBalance(any(), any(), any(), any());
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should reject idempotent request when txHash was processed for a different user")
    void deposit_idempotentReplay_differentUser_throwsDuplicateResource() {
        UUID userId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        String txHash = "0xalreadyprocessedbyother";
        DepositRequest request = new DepositRequest("USDT", new BigDecimal("500.00000000"), txHash);

        Transaction existingTx =
                new Transaction(
                        UUID.randomUUID(),
                        otherUserId,
                        TransactionType.DEPOSIT,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        txHash,
                        Instant.now().minusSeconds(60),
                        Instant.now().minusSeconds(60));

        when(walletRepository.findCompletedTransactionByTxHash(txHash))
                .thenReturn(Optional.of(existingTx));

        assertThatThrownBy(() -> walletService.deposit(userId, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Transaction hash already processed for another account")
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));

        verify(walletRepository, never()).insertTransaction(any());
        verify(walletRepository, never()).upsertBalance(any(), any(), any(), any());
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should reject unsupported asset with INVALID_INPUT")
    void deposit_unsupportedAsset_throwsException() {
        UUID userId = UUID.randomUUID();
        DepositRequest request = new DepositRequest("SHIB", new BigDecimal("100"), null);

        assertThatThrownBy(() -> walletService.deposit(userId, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Unsupported asset: SHIB")
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    @DisplayName("Should reject non-positive amount with INVALID_AMOUNT")
    void deposit_nonPositiveAmount_throwsException() {
        UUID userId = UUID.randomUUID();
        DepositRequest requestZero = new DepositRequest("USDT", BigDecimal.ZERO, null);
        DepositRequest requestNegative =
                new DepositRequest("USDT", new BigDecimal("-10.00000000"), null);

        assertThatThrownBy(() -> walletService.deposit(userId, requestZero))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Amount must be strictly positive")
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));

        assertThatThrownBy(() -> walletService.deposit(userId, requestNegative))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Amount must be strictly positive")
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));
    }

    @Test
    @DisplayName("Should reject amount exceeding 8 decimal places with INVALID_AMOUNT")
    void deposit_excessiveScale_throwsException() {
        UUID userId = UUID.randomUUID();
        DepositRequest request = new DepositRequest("BTC", new BigDecimal("0.123456789"), null);

        assertThatThrownBy(() -> walletService.deposit(userId, request))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Amount precision cannot exceed 8 decimal places")
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));
    }

    @Test
    @DisplayName("Should throw NullPointerException when userId or request is null")
    void deposit_nullArguments_throwsException() {
        UUID userId = UUID.randomUUID();
        DepositRequest request = new DepositRequest("BTC", BigDecimal.ONE, null);

        assertThatThrownBy(() -> walletService.deposit(null, request))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId must not be null");

        assertThatThrownBy(() -> walletService.deposit(userId, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("request must not be null");
    }

    @Test
    @DisplayName(
            "Should successfully retrieve non-zero balances mapped to BalanceResponse with formatted amounts")
    void getBalances_success() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        Balance btcBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "BTC",
                        new BigDecimal("1.50000000"),
                        new BigDecimal("0.50000000"),
                        1L,
                        now,
                        now);
        Balance usdtBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("100.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        now,
                        now);

        when(walletRepository.findNonZeroBalances(userId))
                .thenReturn(List.of(btcBalance, usdtBalance));

        List<BalanceResponse> responses = walletService.getBalances(userId);

        assertThat(responses).hasSize(2);

        BalanceResponse btcResp = responses.get(0);
        assertThat(btcResp.asset()).isEqualTo("BTC");
        assertThat(btcResp.available()).isEqualTo("1.50000000");
        assertThat(btcResp.locked()).isEqualTo("0.50000000");
        assertThat(btcResp.total()).isEqualTo("2.00000000");

        BalanceResponse usdtResp = responses.get(1);
        assertThat(usdtResp.asset()).isEqualTo("USDT");
        assertThat(usdtResp.available()).isEqualTo("100.00000000");
        assertThat(usdtResp.locked()).isEqualTo("0.00000000");
        assertThat(usdtResp.total()).isEqualTo("100.00000000");

        verify(walletRepository).findNonZeroBalances(userId);
    }

    @Test
    @DisplayName("Should return empty list when user has no non-zero balances")
    void getBalances_empty() {
        UUID userId = UUID.randomUUID();
        when(walletRepository.findNonZeroBalances(userId)).thenReturn(List.of());

        List<BalanceResponse> responses = walletService.getBalances(userId);

        assertThat(responses).isEmpty();
        verify(walletRepository).findNonZeroBalances(userId);
    }

    @Test
    @DisplayName("Should throw NullPointerException when getBalances called with null userId")
    void getBalances_nullUserId_throwsException() {
        assertThatThrownBy(() -> walletService.getBalances(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId must not be null");
    }

    @Test
    @DisplayName(
            "Should successfully retrieve single balance mapped to BalanceResponse with formatted amounts")
    void getBalance_success() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        Balance btcBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "BTC",
                        new BigDecimal("2.50000000"),
                        new BigDecimal("0.50000000"),
                        1L,
                        now,
                        now);

        when(walletRepository.findBalance(userId, "BTC")).thenReturn(Optional.of(btcBalance));

        BalanceResponse response = walletService.getBalance(userId, "BTC");

        assertThat(response).isNotNull();
        assertThat(response.asset()).isEqualTo("BTC");
        assertThat(response.available()).isEqualTo("2.50000000");
        assertThat(response.locked()).isEqualTo("0.50000000");
        assertThat(response.total()).isEqualTo("3.00000000");

        verify(walletRepository).findBalance(userId, "BTC");
    }

    @Test
    @DisplayName("Should normalize asset symbol with trimming and uppercase conversion")
    void getBalance_caseInsensitiveAndTrim_success() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        Balance btcBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "BTC",
                        new BigDecimal("1.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        now,
                        now);

        when(walletRepository.findBalance(userId, "BTC")).thenReturn(Optional.of(btcBalance));

        BalanceResponse response = walletService.getBalance(userId, "  btc  ");

        assertThat(response.asset()).isEqualTo("BTC");
        assertThat(response.available()).isEqualTo("1.00000000");
        verify(walletRepository).findBalance(userId, "BTC");
    }

    @Test
    @DisplayName(
            "Should throw BusinessException WALLET_NOT_FOUND when user has no balance record for asset")
    void getBalance_notFound_throwsWalletNotFound() {
        UUID userId = UUID.randomUUID();
        when(walletRepository.findBalance(userId, "BTC")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.getBalance(userId, "BTC"))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.WALLET_NOT_FOUND);
                            assertThat(be.getMessage())
                                    .contains("Wallet balance not found for asset: BTC");
                        });

        verify(walletRepository).findBalance(userId, "BTC");
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when asset is not supported")
    void getBalance_unsupportedAsset_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> walletService.getBalance(userId, "DOGE"))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Unsupported asset: DOGE");
                        });

        verify(walletRepository, never()).findBalance(any(), any());
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when asset is blank")
    void getBalance_blankAsset_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> walletService.getBalance(userId, "   "))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Asset symbol must not be blank");
                        });

        verify(walletRepository, never()).findBalance(any(), any());
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when asset is null")
    void getBalance_nullAsset_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> walletService.getBalance(userId, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Asset symbol must not be blank");
                        });

        verify(walletRepository, never()).findBalance(any(), any());
    }

    @Test
    @DisplayName("Should throw NullPointerException when getBalance called with null userId")
    void getBalance_nullUserId_throwsException() {
        assertThatThrownBy(() -> walletService.getBalance(null, "BTC"))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId must not be null");
    }

    @Test
    @DisplayName("Should throw NullPointerException when getTransactions called with null userId")
    void getTransactions_nullUserId_throwsException() {
        assertThatThrownBy(() -> walletService.getTransactions(null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId must not be null");
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when limit is below 1")
    void getTransactions_limitBelowOne_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();
        TransactionQueryRequest request = new TransactionQueryRequest(null, 0, null, null);

        assertThatThrownBy(() -> walletService.getTransactions(userId, request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Limit must be between 1 and 100");
                        });
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when limit exceeds 100")
    void getTransactions_limitAboveMax_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();
        TransactionQueryRequest request = new TransactionQueryRequest(null, 101, null, null);

        assertThatThrownBy(() -> walletService.getTransactions(userId, request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Limit must be between 1 and 100");
                        });
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when type is invalid")
    void getTransactions_invalidType_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();
        TransactionQueryRequest request =
                new TransactionQueryRequest(null, 50, "UNKNOWN_TYPE", null);

        assertThatThrownBy(() -> walletService.getTransactions(userId, request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage())
                                    .contains("Invalid transaction type: UNKNOWN_TYPE");
                        });
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when asset is unsupported")
    void getTransactions_unsupportedAsset_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();
        TransactionQueryRequest request = new TransactionQueryRequest(null, 50, null, "DOGE");

        assertThatThrownBy(() -> walletService.getTransactions(userId, request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Unsupported asset: DOGE");
                        });
    }

    @Test
    @DisplayName("Should throw BusinessException INVALID_INPUT when cursor is malformed")
    void getTransactions_malformedCursor_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();
        TransactionQueryRequest request =
                new TransactionQueryRequest("not-valid-base64-!!!", 50, null, null);

        assertThatThrownBy(() -> walletService.getTransactions(userId, request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(be.getMessage()).contains("Invalid pagination cursor");
                        });
    }

    @Test
    @DisplayName("Should return transactions with hasMore=false when results <= limit")
    void getTransactions_defaultLimitAndNoMore_returnsRecords() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        Transaction tx1 =
                new Transaction(
                        UUID.randomUUID(),
                        userId,
                        TransactionType.DEPOSIT,
                        "BTC",
                        new BigDecimal("1.00000000"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        "tx-1",
                        now,
                        now);

        when(walletRepository.findTransactions(userId, null, null, null, 51))
                .thenReturn(List.of(tx1));

        PaginatedTransactionsResponse response = walletService.getTransactions(userId, null);

        assertThat(response).isNotNull();
        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).id()).isEqualTo(tx1.id());
        assertThat(response.pagination().hasMore()).isFalse();
        assertThat(response.pagination().nextCursor()).isNull();
    }

    @Test
    @DisplayName("Should truncate results and generate nextCursor when results > limit")
    void getTransactions_hasMore_truncatesAndGeneratesNextCursor() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now();
        UUID txId1 = UUID.randomUUID();
        UUID txId2 = UUID.randomUUID();
        UUID txId3 = UUID.randomUUID();

        Transaction tx1 =
                new Transaction(
                        txId1,
                        userId,
                        TransactionType.DEPOSIT,
                        "USDT",
                        new BigDecimal("100"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        "tx-1",
                        now.plusSeconds(2),
                        now.plusSeconds(2));
        Transaction tx2 =
                new Transaction(
                        txId2,
                        userId,
                        TransactionType.DEPOSIT,
                        "USDT",
                        new BigDecimal("200"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        "tx-2",
                        now.plusSeconds(1),
                        now.plusSeconds(1));
        Transaction tx3 =
                new Transaction(
                        txId3,
                        userId,
                        TransactionType.DEPOSIT,
                        "USDT",
                        new BigDecimal("300"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        "tx-3",
                        now,
                        now);

        // Limit requested = 2, repository queried with 3 (limit + 1)
        when(walletRepository.findTransactions(userId, null, null, null, 3))
                .thenReturn(List.of(tx1, tx2, tx3));

        TransactionQueryRequest request = new TransactionQueryRequest(null, 2, null, null);
        PaginatedTransactionsResponse response = walletService.getTransactions(userId, request);

        assertThat(response).isNotNull();
        assertThat(response.items()).hasSize(2); // Truncated to limit
        assertThat(response.items().get(0).id()).isEqualTo(txId1);
        assertThat(response.items().get(1).id()).isEqualTo(txId2);
        assertThat(response.pagination().hasMore()).isTrue();
        assertThat(response.pagination().nextCursor()).isNotNull();

        // Verify decoded cursor matches last item of the page (tx2)
        DecodedCursor decoded = CursorUtils.decode(response.pagination().nextCursor());
        assertThat(decoded.id()).isEqualTo(txId2);
        assertThat(decoded.timestamp()).isEqualTo(tx2.createdAt());
    }

    @Test
    @DisplayName("Should decode composite cursor and pass normalized filters to repository")
    void getTransactions_validFiltersAndCompositeCursor_queriesRepository() {
        UUID userId = UUID.randomUUID();
        Instant cursorTs = Instant.ofEpochMilli(1700000000000L);
        UUID cursorId = UUID.randomUUID();
        String cursor = CursorUtils.encode(cursorTs, cursorId);

        TransactionQueryRequest request = new TransactionQueryRequest(cursor, 10, "deposit", "btc");
        DecodedCursor decodedCursor = new DecodedCursor(cursorTs, cursorId);

        when(walletRepository.findTransactions(
                        userId, decodedCursor, TransactionType.DEPOSIT, "BTC", 11))
                .thenReturn(List.of());

        PaginatedTransactionsResponse response = walletService.getTransactions(userId, request);

        assertThat(response).isNotNull();
        assertThat(response.items()).isEmpty();
        assertThat(response.pagination().hasMore()).isFalse();
        assertThat(response.pagination().nextCursor()).isNull();
        verify(walletRepository)
                .findTransactions(userId, decodedCursor, TransactionType.DEPOSIT, "BTC", 11);
    }

    @Test
    @DisplayName(
            "Should successfully process valid withdrawal and record transaction and DEBIT ledger entry")
    void withdraw_success() {
        UUID userId = UUID.randomUUID();
        WithdrawRequest request = new WithdrawRequest("usdt", new BigDecimal("40.50000000"));
        Balance debitedBalance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("59.50000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.debitAvailableBalance(userId, "USDT", new BigDecimal("40.50000000")))
                .thenReturn(Optional.of(debitedBalance));

        WithdrawResult result = walletService.withdraw(userId, request, "idem-key-1");

        assertThat(result).isNotNull();
        assertThat(result.newlyCreated()).isTrue();
        assertThat(result.transaction().type()).isEqualTo("WITHDRAWAL");
        assertThat(result.transaction().asset()).isEqualTo("USDT");
        assertThat(result.transaction().amount()).isEqualByComparingTo("40.50000000");
        assertThat(result.transaction().fee()).isEqualByComparingTo("0.00000000");
        assertThat(result.transaction().status()).isEqualTo("COMPLETED");

        ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
        verify(walletRepository).insertTransaction(txCaptor.capture());
        assertThat(txCaptor.getValue().idempotencyKey()).isEqualTo("idem-key-1");
        assertThat(txCaptor.getValue().type()).isEqualTo(TransactionType.WITHDRAWAL);

        ArgumentCaptor<LedgerEntry> ledgerCaptor = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(walletRepository).insertLedgerEntry(ledgerCaptor.capture());
        LedgerEntry entry = ledgerCaptor.getValue();
        assertThat(entry.entryType()).isEqualTo(LedgerEntryType.WITHDRAWAL);
        assertThat(entry.direction()).isEqualTo(LedgerDirection.DEBIT);
        assertThat(entry.amount()).isEqualByComparingTo("40.50000000");
        assertThat(entry.balanceAfter()).isEqualByComparingTo("59.50000000");
        assertThat(entry.lockedAfter()).isEqualByComparingTo("0.00000000");
        assertThat(entry.sourceType()).isEqualTo(LedgerSourceType.TRANSACTION);
        assertThat(entry.sourceId()).isEqualTo(txCaptor.getValue().id().toString());
    }

    @Test
    @DisplayName("Should throw InsufficientBalanceException when balance is missing or too low")
    void withdraw_insufficientBalance_throwsException() {
        UUID userId = UUID.randomUUID();
        WithdrawRequest request = new WithdrawRequest("BTC", new BigDecimal("1.5"));

        when(walletRepository.debitAvailableBalance(userId, "BTC", new BigDecimal("1.5")))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.withdraw(userId, request, null))
                .isInstanceOf(InsufficientBalanceException.class)
                .hasMessageContaining("Insufficient available balance");

        verify(walletRepository, never()).insertTransaction(any());
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should return existing transaction on idempotent withdrawal replay")
    void withdraw_idempotentReplay_returnsExisting() {
        UUID userId = UUID.randomUUID();
        String key = "withdraw-idem-1";
        Transaction existingTx =
                new Transaction(
                        UUID.randomUUID(),
                        userId,
                        TransactionType.WITHDRAWAL,
                        "USDT",
                        new BigDecimal("25.00000000"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        null,
                        key,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.findTransactionByUserIdAndIdempotencyKey(userId, key))
                .thenReturn(Optional.of(existingTx));

        WithdrawResult result =
                walletService.withdraw(
                        userId,
                        new WithdrawRequest("USDT", new BigDecimal("25")),
                        "  " + key + " ");

        assertThat(result.newlyCreated()).isFalse();
        assertThat(result.transaction().id()).isEqualTo(existingTx.id());
        verify(walletRepository, never()).debitAvailableBalance(any(), any(), any());
        verify(walletRepository, never()).insertTransaction(any());
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName(
            "Should reject withdrawal with 409 DUPLICATE_RESOURCE when idempotency key has different payload")
    void withdraw_idempotentPayloadMismatch_throwsDuplicateResource() {
        UUID userId = UUID.randomUUID();
        String key = "withdraw-idem-2";
        Transaction existingTx =
                new Transaction(
                        UUID.randomUUID(),
                        userId,
                        TransactionType.WITHDRAWAL,
                        "USDT",
                        new BigDecimal("25.00000000"),
                        BigDecimal.ZERO,
                        TransactionStatus.COMPLETED,
                        null,
                        key,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.findTransactionByUserIdAndIdempotencyKey(userId, key))
                .thenReturn(Optional.of(existingTx));

        assertThatThrownBy(
                        () ->
                                walletService.withdraw(
                                        userId,
                                        new WithdrawRequest("USDT", new BigDecimal("99")),
                                        key))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));

        verify(walletRepository, never()).debitAvailableBalance(any(), any(), any());
    }

    @Test
    @DisplayName("Should reject withdrawal when amount precision exceeds 8 decimals")
    void withdraw_excessivePrecision_throwsInvalidAmount() {
        UUID userId = UUID.randomUUID();
        WithdrawRequest request = new WithdrawRequest("BTC", new BigDecimal("0.123456789"));

        assertThatThrownBy(() -> walletService.withdraw(userId, request, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));
    }
}
