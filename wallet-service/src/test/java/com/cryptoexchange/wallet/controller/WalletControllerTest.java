package com.cryptoexchange.wallet.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReleaseBalanceResponse;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.response.PaginationMeta;
import com.cryptoexchange.wallet.dto.BalanceResponse;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.DepositResult;
import com.cryptoexchange.wallet.dto.PaginatedTransactionsResponse;
import com.cryptoexchange.wallet.dto.TransactionQueryRequest;
import com.cryptoexchange.wallet.dto.TransactionResponse;
import com.cryptoexchange.wallet.dto.WithdrawRequest;
import com.cryptoexchange.wallet.dto.WithdrawResult;
import com.cryptoexchange.wallet.exception.GlobalExceptionHandler;
import com.cryptoexchange.wallet.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.wallet.security.InternalAuthenticationFilter;
import com.cryptoexchange.wallet.service.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class WalletControllerTest {

    @Mock private WalletService walletService;
    @Mock private ObjectProvider<Tracer> tracerProvider;

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;
    private UUID testUserId;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        testUserId = UUID.randomUUID();

        Http401AuthenticationEntryPoint entryPoint =
                new Http401AuthenticationEntryPoint(objectMapper, tracerProvider);
        InternalAuthenticationFilter authFilter = new InternalAuthenticationFilter(entryPoint);
        GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler(tracerProvider);

        WalletController controller = new WalletController(walletService);
        mockMvc =
                MockMvcBuilders.standaloneSetup(controller)
                        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                        .setControllerAdvice(exceptionHandler)
                        .addFilters(authFilter)
                        .build();
    }

    @Test
    @DisplayName("POST /deposit should return 201 Created with data.transaction envelope")
    void deposit_validRequest_returns201Created() throws Exception {
        DepositRequest request =
                new DepositRequest("USDT", new BigDecimal("10000.00000000"), "tx-hash-1");
        TransactionResponse txResponse =
                buildTransactionResponse("USDT", new BigDecimal("10000.00000000"), "tx-hash-1");

        when(walletService.deposit(eq(testUserId), any(DepositRequest.class)))
                .thenReturn(new DepositResult(txResponse, true));

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.transaction.id").value(txResponse.id().toString()))
                .andExpect(jsonPath("$.data.transaction.userId").value(testUserId.toString()))
                .andExpect(jsonPath("$.data.transaction.type").value("DEPOSIT"))
                .andExpect(jsonPath("$.data.transaction.asset").value("USDT"))
                .andExpect(jsonPath("$.data.transaction.amount").value("10000.00000000"))
                .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.transaction.txHash").value("tx-hash-1"));

        verify(walletService).deposit(eq(testUserId), any(DepositRequest.class));
    }

    @Test
    @DisplayName("POST /deposit should return 200 OK on idempotent replay")
    void deposit_idempotentReplay_returns200Ok() throws Exception {
        DepositRequest request =
                new DepositRequest("USDT", new BigDecimal("10000.00000000"), "tx-hash-1");
        TransactionResponse txResponse =
                buildTransactionResponse("USDT", new BigDecimal("10000.00000000"), "tx-hash-1");

        when(walletService.deposit(eq(testUserId), any(DepositRequest.class)))
                .thenReturn(new DepositResult(txResponse, false));

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.id").value(txResponse.id().toString()))
                .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"));
    }

    @Test
    @DisplayName("POST /api/v1/wallet/deposit should also return 201 Created")
    void deposit_directPath_returns201Created() throws Exception {
        DepositRequest request = new DepositRequest("BTC", new BigDecimal("0.50000000"), null);
        TransactionResponse txResponse =
                buildTransactionResponse("BTC", new BigDecimal("0.50000000"), null);

        when(walletService.deposit(eq(testUserId), any(DepositRequest.class)))
                .thenReturn(new DepositResult(txResponse, true));

        mockMvc.perform(
                        post("/api/v1/wallet/deposit")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.transaction.asset").value("BTC"))
                .andExpect(jsonPath("$.data.transaction.amount").value("0.50000000"));
    }

    @Test
    @DisplayName("POST /deposit should return 400 Bad Request on blank asset")
    void deposit_blankAsset_returns400() throws Exception {
        DepositRequest request = new DepositRequest("  ", new BigDecimal("100"), null);

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("asset"));
    }

    @Test
    @DisplayName("POST /deposit should return 400 Bad Request on non-positive amount")
    void deposit_nonPositiveAmount_returns400() throws Exception {
        DepositRequest request = new DepositRequest("USDT", new BigDecimal("-10"), null);

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("amount"));
    }

    @Test
    @DisplayName("GET /balances should return 200 OK with list of balances")
    void getBalances_validUser_returns200OkWithBalances() throws Exception {
        BalanceResponse btcResp =
                new BalanceResponse("BTC", "1.50000000", "0.50000000", "2.00000000");
        BalanceResponse usdtResp =
                new BalanceResponse("USDT", "100.00000000", "0.00000000", "100.00000000");

        when(walletService.getBalances(testUserId)).thenReturn(List.of(btcResp, usdtResp));

        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].asset").value("BTC"))
                .andExpect(jsonPath("$.data[0].available").value("1.50000000"))
                .andExpect(jsonPath("$.data[0].locked").value("0.50000000"))
                .andExpect(jsonPath("$.data[0].total").value("2.00000000"))
                .andExpect(jsonPath("$.data[1].asset").value("USDT"))
                .andExpect(jsonPath("$.data[1].available").value("100.00000000"))
                .andExpect(jsonPath("$.data[1].locked").value("0.00000000"))
                .andExpect(jsonPath("$.data[1].total").value("100.00000000"));

        verify(walletService).getBalances(testUserId);
    }

    @Test
    @DisplayName("GET /api/v1/wallet/balances should also return 200 OK with list of balances")
    void getBalances_canonicalPath_returns200Ok() throws Exception {
        BalanceResponse solResp =
                new BalanceResponse("SOL", "50.00000000", "0.00000000", "50.00000000");

        when(walletService.getBalances(testUserId)).thenReturn(List.of(solResp));

        mockMvc.perform(
                        get("/api/v1/wallet/balances")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].asset").value("SOL"))
                .andExpect(jsonPath("$.data[0].available").value("50.00000000"))
                .andExpect(jsonPath("$.data[0].locked").value("0.00000000"))
                .andExpect(jsonPath("$.data[0].total").value("50.00000000"));

        verify(walletService).getBalances(testUserId);
    }

    @Test
    @DisplayName("GET /balances should return 200 OK with empty array [] when user has no balances")
    void getBalances_emptyBalances_returns200OkWithEmptyList() throws Exception {
        when(walletService.getBalances(testUserId)).thenReturn(List.of());

        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());

        verify(walletService).getBalances(testUserId);
    }

    @Test
    @DisplayName(
            "GET /balances with malformed authentication header should return 401 Token Invalid")
    void getBalances_malformedAuthHeader_returns401() throws Exception {
        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, "not-a-valid-uuid")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("GET /balances/{asset} should return 200 OK with single balance record")
    void getBalance_validAsset_returns200Ok() throws Exception {
        BalanceResponse btcResp =
                new BalanceResponse("BTC", "2.50000000", "0.50000000", "3.00000000");
        when(walletService.getBalance(testUserId, "BTC")).thenReturn(btcResp);

        mockMvc.perform(
                        get("/balances/BTC")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.asset").value("BTC"))
                .andExpect(jsonPath("$.data.available").value("2.50000000"))
                .andExpect(jsonPath("$.data.locked").value("0.50000000"))
                .andExpect(jsonPath("$.data.total").value("3.00000000"));

        verify(walletService).getBalance(testUserId, "BTC");
    }

    @Test
    @DisplayName(
            "GET /api/v1/wallet/balances/{asset} should also return 200 OK with single balance")
    void getBalance_canonicalPath_returns200Ok() throws Exception {
        BalanceResponse ethResp =
                new BalanceResponse("ETH", "10.00000000", "0.00000000", "10.00000000");
        when(walletService.getBalance(testUserId, "ETH")).thenReturn(ethResp);

        mockMvc.perform(
                        get("/api/v1/wallet/balances/ETH")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.asset").value("ETH"))
                .andExpect(jsonPath("$.data.available").value("10.00000000"))
                .andExpect(jsonPath("$.data.locked").value("0.00000000"))
                .andExpect(jsonPath("$.data.total").value("10.00000000"));

        verify(walletService).getBalance(testUserId, "ETH");
    }

    @Test
    @DisplayName("GET /balances/{asset} should return 404 WALLET_NOT_FOUND when balance not found")
    void getBalance_notFound_returns404() throws Exception {
        when(walletService.getBalance(testUserId, "BTC"))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.WALLET_NOT_FOUND,
                                "Wallet balance not found for asset: BTC"));

        mockMvc.perform(
                        get("/balances/BTC")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Wallet balance not found for asset: BTC"));

        verify(walletService).getBalance(testUserId, "BTC");
    }

    @Test
    @DisplayName("GET /balances/{asset} should return 400 INVALID_INPUT on unsupported asset")
    void getBalance_unsupportedAsset_returns400() throws Exception {
        when(walletService.getBalance(testUserId, "DOGE"))
                .thenThrow(
                        new BusinessException(ErrorCode.INVALID_INPUT, "Unsupported asset: DOGE"));

        mockMvc.perform(
                        get("/balances/DOGE")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Unsupported asset: DOGE"));

        verify(walletService).getBalance(testUserId, "DOGE");
    }

    @Test
    @DisplayName("GET /balances/{asset} with malformed authentication header should return 401")
    void getBalance_malformedAuthHeader_returns401() throws Exception {
        mockMvc.perform(
                        get("/balances/BTC")
                                .header(HeaderConstants.X_USER_ID, "not-a-valid-uuid")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("GET /transactions should return 200 OK with paginated transactions and envelope")
    void getTransactions_validRequest_returns200OkWithPagination() throws Exception {
        TransactionResponse txResp =
                buildTransactionResponse("BTC", new BigDecimal("1.50000000"), "tx-hash-btc");
        PaginatedTransactionsResponse serviceResponse =
                new PaginatedTransactionsResponse(
                        List.of(txResp), new PaginationMeta("next-cursor-token", true));

        when(walletService.getTransactions(eq(testUserId), any(TransactionQueryRequest.class)))
                .thenReturn(serviceResponse);

        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(txResp.id().toString()))
                .andExpect(jsonPath("$.data[0].asset").value("BTC"))
                .andExpect(jsonPath("$.data[0].amount").value("1.50000000"))
                .andExpect(jsonPath("$.pagination.nextCursor").value("next-cursor-token"))
                .andExpect(jsonPath("$.pagination.hasMore").value(true));

        verify(walletService)
                .getTransactions(
                        eq(testUserId), eq(new TransactionQueryRequest(null, null, null, null)));
    }

    @Test
    @DisplayName("GET /api/v1/wallet/transactions canonical path should return 200 OK")
    void getTransactions_canonicalPath_returns200Ok() throws Exception {
        PaginatedTransactionsResponse serviceResponse =
                new PaginatedTransactionsResponse(List.of(), new PaginationMeta(null, false));

        when(walletService.getTransactions(eq(testUserId), any(TransactionQueryRequest.class)))
                .thenReturn(serviceResponse);

        mockMvc.perform(
                        get("/api/v1/wallet/transactions")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination.hasMore").value(false));

        verify(walletService)
                .getTransactions(
                        eq(testUserId), eq(new TransactionQueryRequest(null, null, null, null)));
    }

    @Test
    @DisplayName("GET /transactions should pass all query params to walletService")
    void getTransactions_withQueryParams_passesToService() throws Exception {
        PaginatedTransactionsResponse serviceResponse =
                new PaginatedTransactionsResponse(List.of(), new PaginationMeta(null, false));

        when(walletService.getTransactions(eq(testUserId), any(TransactionQueryRequest.class)))
                .thenReturn(serviceResponse);

        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .param("cursor", "cursor-abc")
                                .param("limit", "25")
                                .param("type", "DEPOSIT")
                                .param("asset", "USDT")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        verify(walletService)
                .getTransactions(
                        eq(testUserId),
                        eq(new TransactionQueryRequest("cursor-abc", 25, "DEPOSIT", "USDT")));
    }

    @Test
    @DisplayName("GET /transactions should return 400 when service throws INVALID_INPUT")
    void getTransactions_serviceThrowsInvalidInput_returns400() throws Exception {
        when(walletService.getTransactions(eq(testUserId), any(TransactionQueryRequest.class)))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.INVALID_INPUT, "Limit must be between 1 and 100"));

        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .param("limit", "150")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Limit must be between 1 and 100"));
    }

    @Test
    @DisplayName("GET /transactions with malformed auth header should return 401")
    void getTransactions_malformedAuthHeader_returns401() throws Exception {
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, "not-a-valid-uuid")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName(
            "POST /api/v1/wallet/withdraw should return 201 Created with data.transaction envelope")
    void withdraw_validRequest_returns201Created() throws Exception {
        WithdrawRequest request = new WithdrawRequest("USDT", new BigDecimal("250.00000000"));
        TransactionResponse txResponse =
                new TransactionResponse(
                        UUID.randomUUID(),
                        testUserId,
                        "WITHDRAWAL",
                        "USDT",
                        new BigDecimal("250.00000000"),
                        BigDecimal.ZERO,
                        "COMPLETED",
                        null,
                        Instant.now(),
                        Instant.now());

        when(walletService.withdraw(eq(testUserId), any(WithdrawRequest.class), eq("idem-1")))
                .thenReturn(new WithdrawResult(txResponse, true));

        mockMvc.perform(
                        post("/api/v1/wallet/withdraw")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .header("Idempotency-Key", "idem-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.transaction.id").value(txResponse.id().toString()))
                .andExpect(jsonPath("$.data.transaction.type").value("WITHDRAWAL"))
                .andExpect(jsonPath("$.data.transaction.asset").value("USDT"))
                .andExpect(jsonPath("$.data.transaction.amount").value("250.00000000"))
                .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"));

        verify(walletService).withdraw(eq(testUserId), any(WithdrawRequest.class), eq("idem-1"));
    }

    @Test
    @DisplayName("POST /withdraw should return 200 OK on idempotent replay")
    void withdraw_idempotentReplay_returns200Ok() throws Exception {
        WithdrawRequest request = new WithdrawRequest("USDT", new BigDecimal("250.00000000"));
        TransactionResponse txResponse =
                new TransactionResponse(
                        UUID.randomUUID(),
                        testUserId,
                        "WITHDRAWAL",
                        "USDT",
                        new BigDecimal("250.00000000"),
                        BigDecimal.ZERO,
                        "COMPLETED",
                        null,
                        Instant.now(),
                        Instant.now());

        when(walletService.withdraw(eq(testUserId), any(WithdrawRequest.class), eq("idem-1")))
                .thenReturn(new WithdrawResult(txResponse, false));

        mockMvc.perform(
                        post("/withdraw")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .header("Idempotency-Key", "idem-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transaction.id").value(txResponse.id().toString()))
                .andExpect(jsonPath("$.data.transaction.type").value("WITHDRAWAL"));
    }

    @Test
    @DisplayName(
            "POST /withdraw should return 400 INSUFFICIENT_BALANCE when balance is insufficient")
    void withdraw_insufficientBalance_returns400() throws Exception {
        WithdrawRequest request = new WithdrawRequest("BTC", new BigDecimal("10.00000000"));

        when(walletService.withdraw(eq(testUserId), any(WithdrawRequest.class), eq(null)))
                .thenThrow(new InsufficientBalanceException("Insufficient available balance"));

        mockMvc.perform(
                        post("/withdraw")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/reserve should return 200 OK with ApiResponse envelope without X-User-Id")
    void reserve_validRequest_returns200Ok() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("250.00000000"));
        ReserveBalanceResponse response =
                new ReserveBalanceResponse(
                        testUserId,
                        orderId,
                        "USDT",
                        new BigDecimal("250.00000000"),
                        new BigDecimal("750.00000000"));

        when(walletService.reserve(any(ReserveBalanceRequest.class))).thenReturn(response);

        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(testUserId.toString()))
                .andExpect(jsonPath("$.data.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.data.asset").value("USDT"))
                .andExpect(jsonPath("$.data.reservedAmount").value("250.00000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("750.00000000"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/reserve should return 400 INSUFFICIENT_BALANCE when balance is low")
    void reserve_insufficientBalance_returns400() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("500.00000000"));

        when(walletService.reserve(any(ReserveBalanceRequest.class)))
                .thenThrow(new InsufficientBalanceException("Insufficient available balance"));

        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/reserve should return 409 CONCURRENT_MODIFICATION on exhausted retries")
    void reserve_concurrentModification_returns409() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReserveBalanceRequest request =
                new ReserveBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("100.00000000"));

        when(walletService.reserve(any(ReserveBalanceRequest.class)))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.CONCURRENT_MODIFICATION,
                                "Unable to reserve balance due to concurrent updates; please retry"));

        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    @DisplayName("POST /internal/v1/wallets/reserve should return 400 when payload is invalid")
    void reserve_invalidPayload_returns400() throws Exception {
        String invalidJson =
                "{\"userId\": null, \"orderId\": \""
                        + UUID.randomUUID()
                        + "\", \"asset\": \"USDT\", \"amount\": \"10.00\"}";

        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/release should return 200 OK with ApiResponse envelope without X-User-Id")
    void release_validRequest_returns200Ok() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("250.00000000"));
        ReleaseBalanceResponse response =
                new ReleaseBalanceResponse(
                        testUserId,
                        orderId,
                        "USDT",
                        new BigDecimal("250.00000000"),
                        new BigDecimal("1000.00000000"));

        when(walletService.release(any(ReleaseBalanceRequest.class))).thenReturn(response);

        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(testUserId.toString()))
                .andExpect(jsonPath("$.data.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.data.asset").value("USDT"))
                .andExpect(jsonPath("$.data.releasedAmount").value("250.00000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("1000.00000000"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/release should return 404 RESOURCE_NOT_FOUND when reservation is missing")
    void release_missingReservation_returns404() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("100.00000000"));

        when(walletService.release(any(ReleaseBalanceRequest.class)))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.RESOURCE_NOT_FOUND,
                                "No reservation found for order: " + orderId));

        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/release should return 400 INSUFFICIENT_BALANCE when locked balance is low")
    void release_insufficientLockedBalance_returns400() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("500.00000000"));

        when(walletService.release(any(ReleaseBalanceRequest.class)))
                .thenThrow(
                        new InsufficientBalanceException(
                                "Insufficient locked balance for asset: USDT"));

        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
    }

    @Test
    @DisplayName(
            "POST /internal/v1/wallets/release should return 409 CONCURRENT_MODIFICATION on exhausted retries")
    void release_concurrentModification_returns409() throws Exception {
        UUID orderId = UUID.randomUUID();
        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(
                        testUserId, orderId, "USDT", new BigDecimal("100.00000000"));

        when(walletService.release(any(ReleaseBalanceRequest.class)))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.CONCURRENT_MODIFICATION,
                                "Unable to release balance due to concurrent updates; please retry"));

        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    @DisplayName("POST /internal/v1/wallets/release should return 400 when payload is invalid")
    void release_invalidPayload_returns400() throws Exception {
        String invalidJson =
                "{\"userId\": null, \"orderId\": \""
                        + UUID.randomUUID()
                        + "\", \"asset\": \"USDT\", \"amount\": \"10.00\"}";

        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private TransactionResponse buildTransactionResponse(
            String asset, BigDecimal amount, String txHash) {
        return new TransactionResponse(
                UUID.randomUUID(),
                testUserId,
                "DEPOSIT",
                asset,
                amount,
                BigDecimal.ZERO,
                "COMPLETED",
                txHash,
                Instant.now(),
                Instant.now());
    }
}
