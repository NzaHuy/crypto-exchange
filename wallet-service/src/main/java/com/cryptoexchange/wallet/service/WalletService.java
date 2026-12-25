package com.cryptoexchange.wallet.service;

import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReleaseBalanceResponse;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.BalanceUpdateReason;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.response.PaginationMeta;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.wallet.domain.Balance;
import com.cryptoexchange.wallet.domain.LedgerDirection;
import com.cryptoexchange.wallet.domain.LedgerEntry;
import com.cryptoexchange.wallet.domain.LedgerEntryType;
import com.cryptoexchange.wallet.domain.LedgerSourceType;
import com.cryptoexchange.wallet.domain.OrderSettlement;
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
import com.cryptoexchange.wallet.kafka.BalanceEventPublisher;
import com.cryptoexchange.wallet.repository.WalletRepository;
import com.github.f4b6a3.uuid.UuidCreator;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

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
    private static final int MAX_OPTIMISTIC_LOCK_ATTEMPTS = 10;
    private static final long MIN_BACKOFF_MS = 5L;
    private static final long MAX_BACKOFF_MS = 25L;

    private final WalletRepository walletRepository;
    private final TransactionOperations holdTransactionOperations;
    private final BalanceEventPublisher balanceEventPublisher;

    public WalletService(
            WalletRepository walletRepository,
            TransactionOperations holdTransactionOperations,
            BalanceEventPublisher balanceEventPublisher) {
        this.walletRepository = walletRepository;
        this.holdTransactionOperations = holdTransactionOperations;
        this.balanceEventPublisher = balanceEventPublisher;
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
        balanceEventPublisher.publishAfterCommit(
                userId,
                BalanceUpdateReason.DEPOSIT,
                transactionId.toString(),
                List.of(updatedBalance),
                now);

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
        balanceEventPublisher.publishAfterCommit(
                userId,
                BalanceUpdateReason.WITHDRAWAL,
                transactionId.toString(),
                List.of(updatedBalance),
                now);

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
     * Atomically reserves pre-trade funds for an order by moving {@code amount} from {@code
     * available} to {@code locked} and recording an immutable {@code HOLD_PLACE} ledger entry.
     *
     * <p>Enforces order-scoped idempotency by {@code orderId} and uses optimistic locking on {@code
     * balances.version} with up to 10 short-lived transactional attempts.
     *
     * @param request validated balance reservation request
     * @return reservation response containing reserved amount and resulting available balance
     */
    public ReserveBalanceResponse reserve(ReserveBalanceRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        String asset = validateAndNormalizeAsset(request.asset().code());
        BigDecimal amount = validateAmount(request.amount());
        UUID userId = request.userId();
        UUID orderId = request.orderId();

        Optional<LedgerEntry> existingHold = walletRepository.findHoldPlaceByOrderId(orderId);
        if (existingHold.isPresent()) {
            return resolveIdempotentReserve(existingHold.get(), userId, orderId, asset, amount);
        }

        return executeHoldWithRetry(
                "reserve",
                userId,
                orderId,
                asset,
                () -> attemptReserve(userId, orderId, asset, amount),
                () -> walletRepository.findHoldPlaceByOrderId(orderId),
                existing -> resolveIdempotentReserve(existing, userId, orderId, asset, amount),
                false);
    }

    private ReserveBalanceResponse attemptReserve(
            UUID userId, UUID orderId, String asset, BigDecimal amount) {
        Balance current =
                walletRepository
                        .findBalance(userId, asset)
                        .orElseThrow(
                                () ->
                                        new InsufficientBalanceException(
                                                "Insufficient available balance for asset: "
                                                        + asset));

        if (current.available().compareTo(amount) < 0) {
            throw new InsufficientBalanceException(
                    "Insufficient available balance for asset: " + asset);
        }

        Optional<Balance> updatedOpt =
                walletRepository.reserveBalanceOptimistic(userId, asset, amount, current.version());
        if (updatedOpt.isEmpty()) {
            return null;
        }

        Balance updated = updatedOpt.get();
        Instant now = Instant.now();
        LedgerEntry ledgerEntry =
                new LedgerEntry(
                        UuidCreator.getTimeOrderedEpoch(),
                        userId,
                        asset,
                        LedgerEntryType.HOLD_PLACE,
                        amount,
                        LedgerDirection.DEBIT,
                        updated.available(),
                        updated.locked(),
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds reserved for order " + orderId,
                        now);
        walletRepository.insertLedgerEntry(ledgerEntry);
        balanceEventPublisher.publishAfterCommit(
                userId,
                BalanceUpdateReason.ORDER_RESERVE,
                orderId.toString(),
                List.of(updated),
                now);

        log.info(
                "Successfully reserved balance: user={}, orderId={}, asset={}, amount={}, availableAfter={}, lockedAfter={}",
                userId,
                orderId,
                asset,
                amount,
                updated.available(),
                updated.locked());

        return new ReserveBalanceResponse(
                userId, orderId, Asset.of(asset), amount, updated.available());
    }

    private ReserveBalanceResponse resolveIdempotentReserve(
            LedgerEntry existing, UUID userId, UUID orderId, String asset, BigDecimal amount) {
        validateIdempotentHoldMatch(
                existing,
                userId,
                asset,
                amount,
                "Order ID already reserved with different parameters");
        log.info(
                "Idempotent reserve request detected for orderId {} and user {}. Returning original snapshot.",
                orderId,
                userId);
        return new ReserveBalanceResponse(
                userId, orderId, Asset.of(asset), existing.amount(), existing.balanceAfter());
    }

    /**
     * Atomically releases locked funds for a terminated order by moving {@code amount} from {@code
     * locked} back into {@code available} and recording an immutable {@code HOLD_RELEASE} ledger
     * entry.
     *
     * <p>Enforces order-scoped idempotency by {@code orderId}, validates against the originating
     * {@code HOLD_PLACE} ledger entry, and uses optimistic locking on {@code balances.version} with
     * up to 10 short-lived transactional attempts.
     *
     * @param request validated balance release request
     * @return release response containing released amount and resulting available balance
     */
    public ReleaseBalanceResponse release(ReleaseBalanceRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        String asset = validateAndNormalizeAsset(request.asset().code());
        BigDecimal amount = validateAmount(request.amount());
        UUID userId = request.userId();
        UUID orderId = request.orderId();

        Optional<LedgerEntry> existingRelease = walletRepository.findHoldReleaseByOrderId(orderId);
        if (existingRelease.isPresent()) {
            return resolveIdempotentRelease(existingRelease.get(), userId, orderId, asset, amount);
        }

        LedgerEntry originatingHold = validateOriginatingHold(userId, orderId, asset, amount);

        return executeHoldWithRetry(
                "release",
                userId,
                orderId,
                asset,
                () -> attemptRelease(userId, orderId, asset, amount, originatingHold.amount()),
                () -> walletRepository.findHoldReleaseByOrderId(orderId),
                existing -> resolveIdempotentRelease(existing, userId, orderId, asset, amount),
                true);
    }

    private LedgerEntry validateOriginatingHold(
            UUID userId, UUID orderId, String asset, BigDecimal amount) {
        LedgerEntry originatingHold =
                walletRepository
                        .findHoldPlaceByOrderId(orderId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "No reservation found for order: " + orderId));

        if (!originatingHold.userId().equals(userId) || !originatingHold.asset().equals(asset)) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "Release parameters do not match original reservation for order: " + orderId);
        }

        if (amount.compareTo(originatingHold.amount()) > 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_AMOUNT,
                    "Release amount exceeds reserved amount for order: " + orderId);
        }
        return originatingHold;
    }

    private ReleaseBalanceResponse attemptRelease(
            UUID userId, UUID orderId, String asset, BigDecimal amount, BigDecimal reserved) {
        Balance current =
                walletRepository
                        .findBalance(userId, asset)
                        .orElseThrow(
                                () ->
                                        new InsufficientBalanceException(
                                                "Insufficient locked balance for asset: " + asset));

        if (current.locked().compareTo(amount) < 0) {
            throw new InsufficientBalanceException(
                    "Insufficient locked balance for asset: " + asset);
        }

        OrderSettlement progress =
                walletRepository.findOrderSettlement(orderId).orElse(OrderSettlement.EMPTY);
        if (progress.hasPendingFills()) {
            throw new BusinessException(
                    ErrorCode.CONCURRENT_MODIFICATION,
                    "Order has fills awaiting settlement: " + orderId);
        }
        if (progress.legacyTerminationPending()) {
            throw new BusinessException(
                    ErrorCode.CONCURRENT_MODIFICATION,
                    "Order has a legacy termination awaiting reconciliation: " + orderId);
        }
        BigDecimal settledRelease =
                walletRepository
                        .findSettlementReleaseByOrderId(orderId)
                        .map(LedgerEntry::amount)
                        .orElse(BigDecimal.ZERO);
        if (amount.compareTo(progress.remainingHold(reserved, settledRelease)) > 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_AMOUNT,
                    "Release amount exceeds remaining reservation for order: " + orderId);
        }

        Optional<Balance> updatedOpt =
                walletRepository.releaseBalanceOptimistic(userId, asset, amount, current.version());
        if (updatedOpt.isEmpty()) {
            return null;
        }

        Balance updated = updatedOpt.get();
        Instant now = Instant.now();
        LedgerEntry ledgerEntry =
                new LedgerEntry(
                        UuidCreator.getTimeOrderedEpoch(),
                        userId,
                        asset,
                        LedgerEntryType.HOLD_RELEASE,
                        amount,
                        LedgerDirection.CREDIT,
                        updated.available(),
                        updated.locked(),
                        LedgerSourceType.ORDER,
                        orderId.toString(),
                        "Funds released for order " + orderId,
                        now);
        walletRepository.insertLedgerEntry(ledgerEntry);
        balanceEventPublisher.publishAfterCommit(
                userId,
                BalanceUpdateReason.ORDER_RELEASE,
                orderId.toString(),
                List.of(updated),
                now);

        log.info(
                "Successfully released balance: user={}, orderId={}, asset={}, amount={}, availableAfter={}, lockedAfter={}",
                userId,
                orderId,
                asset,
                amount,
                updated.available(),
                updated.locked());

        return new ReleaseBalanceResponse(
                userId, orderId, Asset.of(asset), amount, updated.available());
    }

    private ReleaseBalanceResponse resolveIdempotentRelease(
            LedgerEntry existing, UUID userId, UUID orderId, String asset, BigDecimal amount) {
        validateIdempotentHoldMatch(
                existing,
                userId,
                asset,
                amount,
                "Order ID already released with different parameters");
        log.info(
                "Idempotent release request detected for orderId {} and user {}. Returning original snapshot.",
                orderId,
                userId);
        return new ReleaseBalanceResponse(
                userId, orderId, Asset.of(asset), existing.amount(), existing.balanceAfter());
    }

    private <T> T executeHoldWithRetry(
            String operation,
            UUID userId,
            UUID orderId,
            String asset,
            Supplier<T> attemptAction,
            Supplier<Optional<LedgerEntry>> concurrentLookup,
            Function<LedgerEntry, T> idempotentResolver,
            boolean fallbackOnInsufficientBalance) {
        for (int attempt = 1; attempt <= MAX_OPTIMISTIC_LOCK_ATTEMPTS; attempt++) {
            try {
                T response = holdTransactionOperations.execute(status -> attemptAction.get());
                if (response != null) {
                    return response;
                }
            } catch (DataIntegrityViolationException ex) {
                Optional<LedgerEntry> concurrentEntry = concurrentLookup.get();
                if (concurrentEntry.isPresent()) {
                    return idempotentResolver.apply(concurrentEntry.get());
                }
                throw ex;
            } catch (InsufficientBalanceException ex) {
                if (fallbackOnInsufficientBalance) {
                    Optional<LedgerEntry> concurrentEntry = concurrentLookup.get();
                    if (concurrentEntry.isPresent()) {
                        return idempotentResolver.apply(concurrentEntry.get());
                    }
                }
                throw ex;
            }

            if (attempt < MAX_OPTIMISTIC_LOCK_ATTEMPTS) {
                sleepOptimisticBackoff();
            }
        }

        log.warn(
                "Exhausted {} optimistic lock attempts to {} balance: user={}, orderId={}, asset={}",
                MAX_OPTIMISTIC_LOCK_ATTEMPTS,
                operation,
                userId,
                orderId,
                asset);
        throw new BusinessException(
                ErrorCode.CONCURRENT_MODIFICATION,
                "Unable to " + operation + " balance due to concurrent updates; please retry");
    }

    private static void validateIdempotentHoldMatch(
            LedgerEntry existing,
            UUID userId,
            String asset,
            BigDecimal amount,
            String mismatchMessage) {
        if (!existing.userId().equals(userId)
                || !existing.asset().equals(asset)
                || existing.amount().compareTo(amount) != 0) {
            throw new BusinessException(ErrorCode.DUPLICATE_RESOURCE, mismatchMessage);
        }
    }

    private static void sleepOptimisticBackoff() {
        long delayMs = ThreadLocalRandom.current().nextLong(MIN_BACKOFF_MS, MAX_BACKOFF_MS + 1);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(
                    ErrorCode.CONCURRENT_MODIFICATION,
                    "Balance reservation interrupted while retrying optimistic lock conflict");
        }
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
