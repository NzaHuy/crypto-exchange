package com.cryptoexchange.wallet.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReleaseBalanceResponse;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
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
import com.cryptoexchange.wallet.domain.OrderSettlement;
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
import com.cryptoexchange.wallet.kafka.BalanceEventPublisher;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {

    @Mock private WalletRepository walletRepository;
    @Mock private BalanceEventPublisher balanceEventPublisher;

    private WalletService walletService;

    @BeforeEach
    void setUp() {
        walletService =
                new WalletService(
                        walletRepository,
                        TransactionOperations.withoutTransaction(),
                        balanceEventPublisher);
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

    @Test
    @DisplayName("Should reserve balance and record HOLD_PLACE DEBIT ledger entry")
    void reserve_success() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("250.00000000");
        ReserveBalanceRequest request = new ReserveBalanceRequest(userId, orderId, "USDT", amount);

        Balance initial =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        2L,
                        Instant.now(),
                        Instant.now());
        Balance updated =
                new Balance(
                        initial.id(),
                        userId,
                        "USDT",
                        new BigDecimal("750.00000000"),
                        new BigDecimal("250.00000000"),
                        3L,
                        initial.createdAt(),
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(initial));
        when(walletRepository.reserveBalanceOptimistic(userId, "USDT", amount, 2L))
                .thenReturn(Optional.of(updated));

        ReserveBalanceResponse response = walletService.reserve(request);

        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.asset().code()).isEqualTo("USDT");
        assertThat(response.reservedAmount()).isEqualByComparingTo("250.00000000");
        assertThat(response.availableBalance()).isEqualByComparingTo("750.00000000");

        ArgumentCaptor<LedgerEntry> ledgerCaptor = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(walletRepository).insertLedgerEntry(ledgerCaptor.capture());
        LedgerEntry entry = ledgerCaptor.getValue();
        assertThat(entry.entryType()).isEqualTo(LedgerEntryType.HOLD_PLACE);
        assertThat(entry.direction()).isEqualTo(LedgerDirection.DEBIT);
        assertThat(entry.sourceType()).isEqualTo(LedgerSourceType.ORDER);
        assertThat(entry.sourceId()).isEqualTo(orderId.toString());
        assertThat(entry.amount()).isEqualByComparingTo("250.00000000");
        assertThat(entry.balanceAfter()).isEqualByComparingTo("750.00000000");
        assertThat(entry.lockedAfter()).isEqualByComparingTo("250.00000000");
    }

    @Test
    @DisplayName("Should retry on optimistic lock version conflict and succeed on next attempt")
    void reserve_versionConflictThenSuccess_retriesAndSucceeds() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");
        ReserveBalanceRequest request = new ReserveBalanceRequest(userId, orderId, "USDT", amount);

        Balance v1 =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());
        Balance v2 =
                new Balance(
                        v1.id(),
                        userId,
                        "USDT",
                        new BigDecimal("400.00000000"),
                        new BigDecimal("100.00000000"),
                        2L,
                        v1.createdAt(),
                        Instant.now());
        Balance v3 =
                new Balance(
                        v1.id(),
                        userId,
                        "USDT",
                        new BigDecimal("300.00000000"),
                        new BigDecimal("200.00000000"),
                        3L,
                        v1.createdAt(),
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findBalance(userId, "USDT"))
                .thenReturn(Optional.of(v1))
                .thenReturn(Optional.of(v2));
        when(walletRepository.reserveBalanceOptimistic(userId, "USDT", amount, 1L))
                .thenReturn(Optional.empty());
        when(walletRepository.reserveBalanceOptimistic(userId, "USDT", amount, 2L))
                .thenReturn(Optional.of(v3));

        ReserveBalanceResponse response = walletService.reserve(request);

        assertThat(response.availableBalance()).isEqualByComparingTo("300.00000000");
        verify(walletRepository, times(2)).findBalance(userId, "USDT");
        verify(walletRepository).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should throw 409 CONCURRENT_MODIFICATION when optimistic lock retries exhaust")
    void reserve_versionConflictExhausted_throwsConcurrentModification() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");
        ReserveBalanceRequest request = new ReserveBalanceRequest(userId, orderId, "USDT", amount);

        Balance balance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(balance));
        when(walletRepository.reserveBalanceOptimistic(userId, "USDT", amount, 1L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.reserve(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));

        verify(walletRepository, times(10)).reserveBalanceOptimistic(userId, "USDT", amount, 1L);
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should throw 400 INSUFFICIENT_BALANCE immediately when available balance is low")
    void reserve_insufficientBalance_throwsWithoutRetry() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("600.00000000");
        ReserveBalanceRequest request = new ReserveBalanceRequest(userId, orderId, "USDT", amount);

        Balance balance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(balance));

        assertThatThrownBy(() -> walletService.reserve(request))
                .isInstanceOf(InsufficientBalanceException.class);

        verify(walletRepository, never()).reserveBalanceOptimistic(any(), any(), any(), eq(1L));
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should throw 400 INSUFFICIENT_BALANCE when balance row does not exist")
    void reserve_missingBalanceRow_throwsInsufficientBalance() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(userId, orderId, "USDT", new BigDecimal("10"));

        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.reserve(request))
                .isInstanceOf(InsufficientBalanceException.class);

        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    void release_afterAmbiguousLegacySettlementRejectsAdditionalRelease() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal reserved = BigDecimal.TEN;
        BigDecimal released = new BigDecimal("2");
        Instant now = Instant.now();
        Balance balance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        released,
                        reserved.subtract(released),
                        2L,
                        now,
                        now);
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "USDT", reserved)));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(balance));
        when(walletRepository.findOrderSettlement(orderId))
                .thenReturn(
                        Optional.of(
                                new OrderSettlement(BigDecimal.ZERO, BigDecimal.ZERO, null, true)));

        assertThatThrownBy(
                        () ->
                                walletService.release(
                                        new ReleaseBalanceRequest(
                                                userId, orderId, "USDT", released)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex ->
                                assertThat(ex.getErrorCode())
                                        .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));

        verify(walletRepository, never()).releaseBalanceOptimistic(any(), any(), any(), eq(2L));
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should return original balance_after snapshot on idempotent replay by orderId")
    void reserve_idempotentReplay_returnsOriginalSnapshot() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("200.00000000");
        ReserveBalanceRequest request = new ReserveBalanceRequest(userId, orderId, "USDT", amount);

        LedgerEntry existingHold =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_PLACE,
                        amount,
                        LedgerDirection.DEBIT,
                        new BigDecimal("800.00000000"),
                        new BigDecimal("200.00000000"),
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds reserved",
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(existingHold));

        ReserveBalanceResponse response = walletService.reserve(request);

        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.asset().code()).isEqualTo("USDT");
        assertThat(response.reservedAmount()).isEqualByComparingTo("200.00000000");
        assertThat(response.availableBalance()).isEqualByComparingTo("800.00000000");

        verify(walletRepository, never()).findBalance(any(), any());
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName(
            "Should throw 409 DUPLICATE_RESOURCE when orderId is reused with different payload")
    void reserve_idempotentPayloadMismatch_throwsDuplicateResource() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(userId, orderId, "USDT", new BigDecimal("300.00000000"));

        LedgerEntry existingHold =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_PLACE,
                        new BigDecimal("200.00000000"),
                        LedgerDirection.DEBIT,
                        new BigDecimal("800.00000000"),
                        new BigDecimal("200.00000000"),
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds reserved",
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(existingHold));

        assertThatThrownBy(() -> walletService.reserve(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
    }

    @Test
    @DisplayName("Should resolve concurrent duplicate orderId race via unique index fallback")
    void reserve_concurrentDuplicateOrderRace_resolvesIdempotently() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");
        ReserveBalanceRequest request = new ReserveBalanceRequest(userId, orderId, "USDT", amount);

        Balance initial =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        1L,
                        Instant.now(),
                        Instant.now());
        Balance updated =
                new Balance(
                        initial.id(),
                        userId,
                        "USDT",
                        new BigDecimal("400.00000000"),
                        new BigDecimal("100.00000000"),
                        2L,
                        initial.createdAt(),
                        Instant.now());
        LedgerEntry winningHold =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_PLACE,
                        amount,
                        LedgerDirection.DEBIT,
                        new BigDecimal("400.00000000"),
                        new BigDecimal("100.00000000"),
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds reserved",
                        Instant.now());

        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winningHold));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(initial));
        when(walletRepository.reserveBalanceOptimistic(userId, "USDT", amount, 1L))
                .thenReturn(Optional.of(updated));
        doThrow(new DataIntegrityViolationException("duplicate"))
                .when(walletRepository)
                .insertLedgerEntry(any());

        ReserveBalanceResponse response = walletService.reserve(request);

        assertThat(response.availableBalance()).isEqualByComparingTo("400.00000000");
    }

    @Test
    @DisplayName("Should reject reserve with 400 INVALID_INPUT for unsupported asset")
    void reserve_unsupportedAsset_throwsInvalidInput() {
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(
                        UUID.randomUUID(), UUID.randomUUID(), "DOGE", new BigDecimal("10"));

        assertThatThrownBy(() -> walletService.reserve(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    @DisplayName("Should reject reserve with 400 INVALID_AMOUNT when scale exceeds 8")
    void reserve_excessivePrecision_throwsInvalidAmount() {
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(
                        UUID.randomUUID(), UUID.randomUUID(), "BTC", new BigDecimal("0.123456789"));

        assertThatThrownBy(() -> walletService.reserve(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));
    }

    @Test
    @DisplayName("Should release full reserved balance and record HOLD_RELEASE CREDIT ledger entry")
    void release_fullRelease_success() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("250.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        LedgerEntry holdPlace = buildHoldPlace(userId, orderId, "USDT", amount);
        Balance initial =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("750.00000000"),
                        new BigDecimal("250.00000000"),
                        3L,
                        Instant.now(),
                        Instant.now());
        Balance updated =
                new Balance(
                        initial.id(),
                        userId,
                        "USDT",
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        4L,
                        initial.createdAt(),
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.of(holdPlace));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(initial));
        when(walletRepository.releaseBalanceOptimistic(userId, "USDT", amount, 3L))
                .thenReturn(Optional.of(updated));

        ReleaseBalanceResponse response = walletService.release(request);

        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.asset().code()).isEqualTo("USDT");
        assertThat(response.releasedAmount()).isEqualByComparingTo("250.00000000");
        assertThat(response.availableBalance()).isEqualByComparingTo("1000.00000000");

        ArgumentCaptor<LedgerEntry> ledgerCaptor = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(walletRepository).insertLedgerEntry(ledgerCaptor.capture());
        LedgerEntry entry = ledgerCaptor.getValue();
        assertThat(entry.entryType()).isEqualTo(LedgerEntryType.HOLD_RELEASE);
        assertThat(entry.direction()).isEqualTo(LedgerDirection.CREDIT);
        assertThat(entry.sourceType()).isEqualTo(LedgerSourceType.ORDER);
        assertThat(entry.sourceId()).isEqualTo(orderId.toString());
        assertThat(entry.amount()).isEqualByComparingTo("250.00000000");
        assertThat(entry.balanceAfter()).isEqualByComparingTo("1000.00000000");
        assertThat(entry.lockedAfter()).isEqualByComparingTo("0.00000000");
    }

    @Test
    @DisplayName("Should allow partial release when amount is less than originating HOLD_PLACE")
    void release_partialRelease_success() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal reserved = new BigDecimal("500.00000000");
        BigDecimal releaseAmount = new BigDecimal("200.00000000");
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(userId, orderId, "USDT", releaseAmount);

        LedgerEntry holdPlace = buildHoldPlace(userId, orderId, "USDT", reserved);
        Balance initial =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        new BigDecimal("200.00000000"),
                        5L,
                        Instant.now(),
                        Instant.now());
        Balance updated =
                new Balance(
                        initial.id(),
                        userId,
                        "USDT",
                        new BigDecimal("700.00000000"),
                        BigDecimal.ZERO,
                        6L,
                        initial.createdAt(),
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.of(holdPlace));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(initial));
        when(walletRepository.releaseBalanceOptimistic(userId, "USDT", releaseAmount, 5L))
                .thenReturn(Optional.of(updated));

        ReleaseBalanceResponse response = walletService.release(request);

        assertThat(response.releasedAmount()).isEqualByComparingTo("200.00000000");
        assertThat(response.availableBalance()).isEqualByComparingTo("700.00000000");
    }

    @Test
    @DisplayName("Should return original balance_after snapshot on idempotent release replay")
    void release_idempotentReplay_returnsOriginalSnapshot() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("200.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        LedgerEntry existingRelease =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_RELEASE,
                        amount,
                        LedgerDirection.CREDIT,
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds released",
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId))
                .thenReturn(Optional.of(existingRelease));

        ReleaseBalanceResponse response = walletService.release(request);

        assertThat(response.userId()).isEqualTo(userId);
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.asset().code()).isEqualTo("USDT");
        assertThat(response.releasedAmount()).isEqualByComparingTo("200.00000000");
        assertThat(response.availableBalance()).isEqualByComparingTo("1000.00000000");

        verify(walletRepository, never()).findHoldPlaceByOrderId(any());
        verify(walletRepository, never()).findBalance(any(), any());
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName(
            "Should throw 409 DUPLICATE_RESOURCE when release orderId is reused with different payload")
    void release_idempotentPayloadMismatch_throwsDuplicateResource() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(userId, orderId, "USDT", new BigDecimal("150.00000000"));

        LedgerEntry existingRelease =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_RELEASE,
                        new BigDecimal("200.00000000"),
                        LedgerDirection.CREDIT,
                        new BigDecimal("1000.00000000"),
                        BigDecimal.ZERO,
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds released",
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId))
                .thenReturn(Optional.of(existingRelease));

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));

        verify(walletRepository, never()).findHoldPlaceByOrderId(any());
    }

    @Test
    @DisplayName("Should throw 404 RESOURCE_NOT_FOUND when no originating HOLD_PLACE exists")
    void release_missingOriginatingHold_throwsResourceNotFound() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(userId, orderId, "USDT", new BigDecimal("100.00000000"));

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));

        verify(walletRepository, never()).findBalance(any(), any());
    }

    @Test
    @DisplayName(
            "Should throw 400 INVALID_INPUT when release userId or asset differs from HOLD_PLACE")
    void release_mismatchedOriginatingHold_throwsInvalidInput() {
        UUID userId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(otherUserId, orderId, "USDT", amount)));

        assertThatThrownBy(
                        () ->
                                walletService.release(
                                        new ReleaseBalanceRequest(userId, orderId, "USDT", amount)))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));

        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "BTC", amount)));

        assertThatThrownBy(
                        () ->
                                walletService.release(
                                        new ReleaseBalanceRequest(userId, orderId, "USDT", amount)))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    @DisplayName("Should throw 400 INVALID_AMOUNT when release amount exceeds HOLD_PLACE amount")
    void release_amountExceedsOriginatingHold_throwsInvalidAmount() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(userId, orderId, "USDT", new BigDecimal("300.00000000"));

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(
                        Optional.of(
                                buildHoldPlace(
                                        userId, orderId, "USDT", new BigDecimal("200.00000000"))));

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));

        verify(walletRepository, never()).findBalance(any(), any());
    }

    @Test
    @DisplayName("Should throw 400 INSUFFICIENT_BALANCE immediately when locked balance is low")
    void release_insufficientLockedBalance_throwsWithoutRetry() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("200.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        Balance balance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("900.00000000"),
                        new BigDecimal("100.00000000"),
                        2L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "USDT", amount)));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(balance));

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(InsufficientBalanceException.class)
                .hasMessageContaining("Insufficient locked balance");

        verify(walletRepository, never()).releaseBalanceOptimistic(any(), any(), any(), eq(2L));
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should throw 400 INSUFFICIENT_BALANCE when balance row is missing during release")
    void release_missingBalanceRow_throwsInsufficientBalance() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("50.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "USDT", amount)));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(InsufficientBalanceException.class);

        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should retry release on optimistic lock version conflict and succeed")
    void release_versionConflictThenSuccess_retriesAndSucceeds() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        Balance v1 =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("400.00000000"),
                        new BigDecimal("200.00000000"),
                        1L,
                        Instant.now(),
                        Instant.now());
        Balance v2 =
                new Balance(
                        v1.id(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        new BigDecimal("100.00000000"),
                        2L,
                        v1.createdAt(),
                        Instant.now());
        Balance v3 =
                new Balance(
                        v1.id(),
                        userId,
                        "USDT",
                        new BigDecimal("600.00000000"),
                        BigDecimal.ZERO,
                        3L,
                        v1.createdAt(),
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "USDT", amount)));
        when(walletRepository.findBalance(userId, "USDT"))
                .thenReturn(Optional.of(v1))
                .thenReturn(Optional.of(v2));
        when(walletRepository.releaseBalanceOptimistic(userId, "USDT", amount, 1L))
                .thenReturn(Optional.empty());
        when(walletRepository.releaseBalanceOptimistic(userId, "USDT", amount, 2L))
                .thenReturn(Optional.of(v3));

        ReleaseBalanceResponse response = walletService.release(request);

        assertThat(response.availableBalance()).isEqualByComparingTo("600.00000000");
        verify(walletRepository, times(2)).findBalance(userId, "USDT");
        verify(walletRepository).insertLedgerEntry(any());
    }

    @Test
    @DisplayName(
            "Should throw 409 CONCURRENT_MODIFICATION when release optimistic lock retries exhaust")
    void release_versionConflictExhausted_throwsConcurrentModification() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        Balance balance =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("400.00000000"),
                        new BigDecimal("100.00000000"),
                        1L,
                        Instant.now(),
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId)).thenReturn(Optional.empty());
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "USDT", amount)));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(balance));
        when(walletRepository.releaseBalanceOptimistic(userId, "USDT", amount, 1L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));

        verify(walletRepository, times(10)).releaseBalanceOptimistic(userId, "USDT", amount, 1L);
        verify(walletRepository, never()).insertLedgerEntry(any());
    }

    @Test
    @DisplayName("Should resolve concurrent duplicate release race via unique index fallback")
    void release_concurrentDuplicateOrderRace_resolvesIdempotently() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal("100.00000000");
        ReleaseBalanceRequest request = new ReleaseBalanceRequest(userId, orderId, "USDT", amount);

        Balance initial =
                new Balance(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        new BigDecimal("400.00000000"),
                        new BigDecimal("100.00000000"),
                        1L,
                        Instant.now(),
                        Instant.now());
        Balance updated =
                new Balance(
                        initial.id(),
                        userId,
                        "USDT",
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        2L,
                        initial.createdAt(),
                        Instant.now());
        LedgerEntry winningRelease =
                new LedgerEntry(
                        UUID.randomUUID(),
                        userId,
                        "USDT",
                        LedgerEntryType.HOLD_RELEASE,
                        amount,
                        LedgerDirection.CREDIT,
                        new BigDecimal("500.00000000"),
                        BigDecimal.ZERO,
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds released",
                        Instant.now());

        when(walletRepository.findHoldReleaseByOrderId(orderId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winningRelease));
        when(walletRepository.findHoldPlaceByOrderId(orderId))
                .thenReturn(Optional.of(buildHoldPlace(userId, orderId, "USDT", amount)));
        when(walletRepository.findBalance(userId, "USDT")).thenReturn(Optional.of(initial));
        when(walletRepository.releaseBalanceOptimistic(userId, "USDT", amount, 1L))
                .thenReturn(Optional.of(updated));
        doThrow(new DataIntegrityViolationException("duplicate"))
                .when(walletRepository)
                .insertLedgerEntry(any());

        ReleaseBalanceResponse response = walletService.release(request);

        assertThat(response.availableBalance()).isEqualByComparingTo("500.00000000");
    }

    @Test
    @DisplayName("Should reject release with 400 INVALID_INPUT for unsupported asset")
    void release_unsupportedAsset_throwsInvalidInput() {
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(
                        UUID.randomUUID(), UUID.randomUUID(), "DOGE", new BigDecimal("10"));

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    @DisplayName("Should reject release with 400 INVALID_AMOUNT when scale exceeds 8")
    void release_excessivePrecision_throwsInvalidAmount() {
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(
                        UUID.randomUUID(), UUID.randomUUID(), "BTC", new BigDecimal("0.123456789"));

        assertThatThrownBy(() -> walletService.release(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_AMOUNT));
    }

    private LedgerEntry buildHoldPlace(UUID userId, UUID orderId, String asset, BigDecimal amount) {
        return new LedgerEntry(
                UUID.randomUUID(),
                userId,
                asset,
                LedgerEntryType.HOLD_PLACE,
                amount,
                LedgerDirection.DEBIT,
                new BigDecimal("500.00000000"),
                amount,
                LedgerSourceType.ORDER,
                orderId.toString(),
                "Funds reserved for order " + orderId,
                Instant.now());
    }
}
