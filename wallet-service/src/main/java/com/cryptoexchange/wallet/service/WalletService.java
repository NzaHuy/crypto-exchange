package com.cryptoexchange.wallet.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.response.PaginationMeta;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.LedgerDirection;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.LedgerEntryType;
import com.cryptoexchange.wallet.domain.LedgerSourceType;
import com.cryptoexchange.wallet.domain.SupportedAsset;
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
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core business service orchestrating balance upserts, immutable financial ledger entries, and
 * user-facing transaction history.
 */
@Service
public class WalletService {

    private static final Logger log = LoggerFactory.getLogger(WalletService.class);
    private static final int MAX_SCALE = 8;
    private static final BigDecimal ZERO_FEE = new BigDecimal("0.00000000");
    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 100;

    private final WalletRepository walletRepository;

    public WalletService(WalletRepository walletRepository) {
        this.walletRepository = walletRepository;
    }

    /**
     * Processes an asset deposit for an authenticated user.
     *
     * <p>Executes an atomic upsert on user balances, writes an append-only ledger entry with
     * balance snapshot, records the transaction record, and defends against duplicate credits via
     * idempotency.
     *
     * @param userId authenticated user identifier
     * @param request deposit request details
     * @return deposit result encapsulating transaction response record and creation state
     */
    @Transactional
    public DepositResult deposit(UUID userId, DepositRequest request) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String asset = validateAndNormalizeAsset(request.asset());
        BigDecimal amount = validateAmount(request.amount());

        String txHash =
                (request.txHash() != null && !request.txHash().isBlank())
                        ? request.txHash().trim()
                        : null;

        // Idempotency guardrail: Return existing completed transaction if matching txHash is
        // presented
        if (txHash != null) {
            Optional<Transaction> existing =
                    walletRepository.findCompletedTransactionByTxHash(txHash);
            if (existing.isPresent()) {
                Transaction existingTx = existing.get();
                if (!existingTx.userId().equals(userId)) {
                    throw new BusinessException(
                            ErrorCode.DUPLICATE_RESOURCE,
                            "Transaction hash already processed for another account");
                }
                log.info(
                        "Idempotent deposit request detected for user {} and txHash {}. Returning existing record.",
                        userId,
                        txHash);
                return new DepositResult(TransactionResponse.from(existingTx), false);
            }
        }

        UUID transactionId = UuidCreator.getTimeOrderedEpoch();
        Instant now = Instant.now();

        // 1. Record user-facing transaction row
        Transaction transaction =
                new Transaction(
                        transactionId,
                        userId,
                        TransactionType.DEPOSIT,
                        asset,
                        amount,
                        ZERO_FEE,
                        TransactionStatus.COMPLETED,
                        txHash,
                        now,
                        now);
        walletRepository.insertTransaction(transaction);

        // 2. Atomic SQL upsert on balances (creates row or increments available)
        UUID defaultBalanceId = UuidCreator.getTimeOrderedEpoch();
        Balance updatedBalance =
                walletRepository.upsertBalance(defaultBalanceId, userId, asset, amount);

        // 3. Record immutable ledger journal entry with 1-to-1 audit trail to transaction
        UUID ledgerEntryId = UuidCreator.getTimeOrderedEpoch();
        LedgerEntry ledgerEntry =
                new LedgerEntry(
                        ledgerEntryId,
                        userId,
                        asset,
                        LedgerEntryType.DEPOSIT,
                        amount,
                        LedgerDirection.CREDIT,
                        updatedBalance.available(),
                        updatedBalance.locked(),
                        LedgerSourceType.TRANSACTION,
                        transactionId.toString(),
                        "Deposit credited to available balance",
                        now);
        walletRepository.insertLedgerEntry(ledgerEntry);

        log.info(
                "Successfully processed deposit: user={}, asset={}, amount={}, balanceAfter={}, txId={}",
                userId,
                asset,
                amount,
                updatedBalance.available(),
                transactionId);

        return new DepositResult(TransactionResponse.from(transaction), true);
    }

    /**
     * Processes an asset withdrawal for an authenticated user.
     *
     * <p>Atomically debits the user's available balance, records a COMPLETED withdrawal
     * transaction, appends an immutable WITHDRAWAL (DEBIT) ledger entry, and enforces optional
     * per-user idempotency via {@code Idempotency-Key}.
     *
     * @param userId authenticated user identifier
     * @param request withdrawal request details
     * @param rawIdempotencyKey optional client-supplied idempotency key
     * @return withdrawal result encapsulating transaction response record and creation state
     */
    @Transactional
    public WithdrawResult withdraw(UUID userId, WithdrawRequest request, String rawIdempotencyKey) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String asset = validateAndNormalizeAsset(request.asset());
        BigDecimal amount = validateAmount(request.amount());

        String idempotencyKey =
                (rawIdempotencyKey != null && !rawIdempotencyKey.isBlank())
                        ? rawIdempotencyKey.trim()
                        : null;

        if (idempotencyKey != null) {
            Optional<Transaction> existing =
                    walletRepository.findTransactionByUserIdAndIdempotencyKey(
                            userId, idempotencyKey);
            if (existing.isPresent()) {
                Transaction existingTx = existing.get();
                if (existingTx.type() != TransactionType.WITHDRAWAL
                        || !existingTx.asset().equals(asset)
                        || existingTx.amount().compareTo(amount) != 0) {
                    throw new BusinessException(
                            ErrorCode.DUPLICATE_RESOURCE,
                            "Idempotency key already used for a different withdrawal request");
                }
                log.info(
                        "Idempotent withdrawal request detected for user {} and idempotencyKey {}. Returning existing record.",
                        userId,
                        idempotencyKey);
                return new WithdrawResult(TransactionResponse.from(existingTx), false);
            }
        }

        Balance updatedBalance =
                walletRepository
                        .debitAvailableBalance(userId, asset, amount)
                        .orElseThrow(
                                () ->
                                        new InsufficientBalanceException(
                                                "Insufficient available balance for asset: "
                                                        + asset));

        UUID transactionId = UuidCreator.getTimeOrderedEpoch();
        Instant now = Instant.now();

        Transaction transaction =
                new Transaction(
                        transactionId,
                        userId,
                        TransactionType.WITHDRAWAL,
                        asset,
                        amount,
                        ZERO_FEE,
                        TransactionStatus.COMPLETED,
                        null,
                        idempotencyKey,
                        now,
                        now);
        walletRepository.insertTransaction(transaction);

        UUID ledgerEntryId = UuidCreator.getTimeOrderedEpoch();
        LedgerEntry ledgerEntry =
                new LedgerEntry(
                        ledgerEntryId,
                        userId,
                        asset,
                        LedgerEntryType.WITHDRAWAL,
                        amount,
                        LedgerDirection.DEBIT,
                        updatedBalance.available(),
                        updatedBalance.locked(),
                        LedgerSourceType.TRANSACTION,
                        transactionId.toString(),
                        "Withdrawal debited from available balance",
                        now);
        walletRepository.insertLedgerEntry(ledgerEntry);

        log.info(
                "Successfully processed withdrawal: user={}, asset={}, amount={}, balanceAfter={}, txId={}",
                userId,
                asset,
                amount,
                updatedBalance.available(),
                transactionId);

        return new WithdrawResult(TransactionResponse.from(transaction), true);
    }

    /**
     * Retrieves all non-zero asset balances for an authenticated user, ordered alphabetically by
     * asset.
     *
     * @param userId authenticated user identifier
     * @return list of non-zero balance response records
     */
    @Transactional(readOnly = true)
    public List<BalanceResponse> getBalances(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");

        List<Balance> balances = walletRepository.findNonZeroBalances(userId);
        log.debug("Retrieved {} non-zero balance(s) for user {}", balances.size(), userId);
        return balances.stream().map(BalanceResponse::from).toList();
    }

    /**
     * Retrieves the balance for an authenticated user for a specific asset.
     *
     * @param userId authenticated user identifier
     * @param asset cryptocurrency asset symbol
     * @return balance response record with amounts formatted to 8 decimal places
     * @throws BusinessException with ErrorCode.INVALID_INPUT if asset is blank or unsupported
     * @throws BusinessException with ErrorCode.WALLET_NOT_FOUND if user has no balance record for
     *     asset
     */
    @Transactional(readOnly = true)
    public BalanceResponse getBalance(UUID userId, String asset) {
        Objects.requireNonNull(userId, "userId must not be null");
        String assetName = validateAndNormalizeAsset(asset);

        Balance balance =
                walletRepository
                        .findBalance(userId, assetName)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.WALLET_NOT_FOUND,
                                                "Wallet balance not found for asset: "
                                                        + assetName));

        log.debug("Retrieved balance for user {} and asset {}", userId, assetName);
        return BalanceResponse.from(balance);
    }

    /**
     * Retrieves a paginated list of transactions for an authenticated user using keyset cursor
     * pagination, filterable by transaction type and asset.
     *
     * @param userId authenticated user identifier
     * @param request transaction history query parameters
     * @return paginated response containing transaction DTOs and cursor metadata
     */
    @Transactional(readOnly = true)
    public PaginatedTransactionsResponse getTransactions(
            UUID userId, TransactionQueryRequest request) {
        Objects.requireNonNull(userId, "userId must not be null");
        TransactionQueryRequest query =
                request == null ? new TransactionQueryRequest(null, null, null, null) : request;

        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT, "Limit must be between 1 and %d".formatted(MAX_LIMIT));
        }

        TransactionType transactionType = null;
        if (query.type() != null && !query.type().isBlank()) {
            try {
                transactionType =
                        TransactionType.valueOf(query.type().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new BusinessException(
                        ErrorCode.INVALID_INPUT, "Invalid transaction type: " + query.type());
            }
        }

        String assetName = null;
        if (query.asset() != null && !query.asset().isBlank()) {
            assetName = validateAndNormalizeAsset(query.asset());
        }

        CursorUtils.DecodedCursor decodedCursor = null;
        if (query.cursor() != null && !query.cursor().isBlank()) {
            try {
                decodedCursor = CursorUtils.decode(query.cursor());
            } catch (IllegalArgumentException e) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "Invalid pagination cursor");
            }
        }

        List<Transaction> transactions =
                walletRepository.findTransactions(
                        userId, decodedCursor, transactionType, assetName, limit + 1);

        boolean hasMore = transactions.size() > limit;
        List<Transaction> pageItems = hasMore ? transactions.subList(0, limit) : transactions;

        String nextCursor = null;
        if (hasMore && !pageItems.isEmpty()) {
            Transaction lastItem = pageItems.get(pageItems.size() - 1);
            nextCursor = CursorUtils.encode(lastItem.createdAt(), lastItem.id());
        }

        List<TransactionResponse> responseDtos =
                pageItems.stream().map(TransactionResponse::from).toList();

        return new PaginatedTransactionsResponse(
                responseDtos, new PaginationMeta(nextCursor, hasMore));
    }

    private BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_AMOUNT, "Amount must be strictly positive");
        }
        if (amount.scale() > MAX_SCALE) {
            throw new BusinessException(
                    ErrorCode.INVALID_AMOUNT,
                    "Amount precision cannot exceed %d decimal places".formatted(MAX_SCALE));
        }
        return amount;
    }

    private String validateAndNormalizeAsset(String rawAsset) {
        if (rawAsset == null || rawAsset.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "Asset symbol must not be blank");
        }
        return SupportedAsset.fromString(rawAsset.trim())
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        ErrorCode.INVALID_INPUT, "Unsupported asset: " + rawAsset))
                .name();
    }
}
