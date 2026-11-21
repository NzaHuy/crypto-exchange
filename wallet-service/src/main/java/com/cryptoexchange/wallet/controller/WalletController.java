package com.cryptoexchange.wallet.controller;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.DepositResponse;
import com.cryptoexchange.wallet.dto.DepositResult;
import com.cryptoexchange.wallet.service.WalletService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
     * @return 201 Created with transaction record wrapped in ApiResponse envelope
     */
    @PostMapping({"/api/v1/wallet/deposit", "/deposit"})
    public ResponseEntity<ApiResponse<DepositResponse>> deposit(
            @AuthenticationPrincipal UUID userId, @Valid @RequestBody DepositRequest request) {
        DepositResult result = walletService.deposit(userId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(new DepositResponse(result.transaction())));
    }
}
