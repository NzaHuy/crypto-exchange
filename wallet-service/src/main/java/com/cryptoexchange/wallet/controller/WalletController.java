package com.cryptoexchange.wallet.controller;

import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReleaseBalanceResponse;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.wallet.dto.BalanceResponse;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.DepositResponse;
import com.cryptoexchange.wallet.dto.DepositResult;
import com.cryptoexchange.wallet.dto.PaginatedTransactionsResponse;
import com.cryptoexchange.wallet.dto.TransactionQueryRequest;
import com.cryptoexchange.wallet.dto.TransactionResponse;
import com.cryptoexchange.wallet.dto.WithdrawRequest;
import com.cryptoexchange.wallet.dto.WithdrawResponse;
import com.cryptoexchange.wallet.dto.WithdrawResult;
import com.cryptoexchange.wallet.service.WalletService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** REST controller exposing wallet management operations including asset deposits. */
@RestController
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    /**
     * Processes an account deposit, crediting the user's available balance and appending to the
     * financial ledger journal.
     *
     * <p>Mapped to /api/v1/wallet/deposit (spec canonical) and /deposit (rewritten by API Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @param request validated deposit request payload
     * @return 201 Created on fresh deposit, or 200 OK on idempotent replay with transaction
     *     envelope
     */
    @PostMapping({"/api/v1/wallet/deposit", "/deposit"})
    public ResponseEntity<ApiResponse<DepositResponse>> deposit(
            @AuthenticationPrincipal UUID userId, @Valid @RequestBody DepositRequest request) {
        DepositResult result = walletService.deposit(userId, request);
        HttpStatus status = result.newlyCreated() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status)
                .body(ApiResponse.ok(new DepositResponse(result.transaction())));
    }

    /**
     * Processes an account withdrawal, debiting the user's available balance and appending a
     * WITHDRAWAL entry to the financial ledger journal.
     *
     * <p>Mapped to /api/v1/wallet/withdraw (spec canonical) and /withdraw (rewritten by API
     * Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @param request validated withdrawal request payload
     * @param idempotencyKey optional client-supplied idempotency key header
     * @return 201 Created on fresh withdrawal, or 200 OK on idempotent replay with transaction
     *     envelope
     */
    @PostMapping({"/api/v1/wallet/withdraw", "/withdraw"})
    public ResponseEntity<ApiResponse<WithdrawResponse>> withdraw(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody WithdrawRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        WithdrawResult result = walletService.withdraw(userId, request, idempotencyKey);
        HttpStatus status = result.newlyCreated() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status)
                .body(ApiResponse.ok(new WithdrawResponse(result.transaction())));
    }

    /**
     * Retrieves all non-zero balances for the authenticated user, ordered alphabetically by asset.
     *
     * <p>Mapped to /api/v1/wallet/balances (spec canonical) and /balances (rewritten by API
     * Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @return 200 OK with list of non-zero balance records wrapped in an ApiResponse envelope
     */
    @GetMapping({"/api/v1/wallet/balances", "/balances"})
    public ResponseEntity<ApiResponse<List<BalanceResponse>>> getBalances(
            @AuthenticationPrincipal UUID userId) {
        List<BalanceResponse> balances = walletService.getBalances(userId);
        return ResponseEntity.ok(ApiResponse.ok(balances));
    }

    /**
     * Retrieves the balance for an authenticated user for a specific asset.
     *
     * <p>Mapped to /api/v1/wallet/balances/{asset} (spec canonical) and /balances/{asset}
     * (rewritten by API Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @param asset cryptocurrency asset symbol
     * @return 200 OK with single balance record wrapped in an ApiResponse envelope
     */
    @GetMapping({"/api/v1/wallet/balances/{asset}", "/balances/{asset}"})
    public ResponseEntity<ApiResponse<BalanceResponse>> getBalance(
            @AuthenticationPrincipal UUID userId, @PathVariable String asset) {
        BalanceResponse balance = walletService.getBalance(userId, asset);
        return ResponseEntity.ok(ApiResponse.ok(balance));
    }

    /**
     * Retrieves paginated transaction history for the authenticated user, supporting keyset cursor
     * pagination and filtering by type and asset.
     *
     * <p>Mapped to /api/v1/wallet/transactions (spec canonical) and /transactions (rewritten by API
     * Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @param query transaction history query parameters (cursor, limit, type, asset)
     * @return 200 OK with paginated transactions wrapped in an ApiResponse envelope
     */
    @GetMapping({"/api/v1/wallet/transactions", "/transactions"})
    public ResponseEntity<ApiResponse<List<TransactionResponse>>> getTransactions(
            @AuthenticationPrincipal UUID userId, TransactionQueryRequest query) {
        PaginatedTransactionsResponse result = walletService.getTransactions(userId, query);
        return ResponseEntity.ok(ApiResponse.ok(result.items(), result.pagination()));
    }

    /**
     * Reserves pre-trade funds for an incoming order by moving {@code amount} from {@code
     * available} to {@code locked} and recording an immutable {@code HOLD_PLACE} ledger entry.
     *
     * <p>Internal inter-service endpoint blocked at the API Gateway perimeter.
     *
     * @param request validated balance reservation request
     * @return 200 OK with reservation summary wrapped in an ApiResponse envelope
     */
    @PostMapping("/internal/v1/wallets/reserve")
    public ResponseEntity<ApiResponse<ReserveBalanceResponse>> reserve(
            @Valid @RequestBody ReserveBalanceRequest request) {
        ReserveBalanceResponse response = walletService.reserve(request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Releases locked funds for a terminated order by moving {@code amount} from {@code locked}
     * back into {@code available} and recording an immutable {@code HOLD_RELEASE} ledger entry.
     *
     * <p>Internal inter-service endpoint blocked at the API Gateway perimeter.
     *
     * @param request validated balance release request
     * @return 200 OK with release summary wrapped in an ApiResponse envelope
     */
    @PostMapping("/internal/v1/wallets/release")
    public ResponseEntity<ApiResponse<ReleaseBalanceResponse>> release(
            @Valid @RequestBody ReleaseBalanceRequest request) {
        ReleaseBalanceResponse response = walletService.release(request);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}
