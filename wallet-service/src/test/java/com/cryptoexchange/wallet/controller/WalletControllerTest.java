package com.cryptoexchange.wallet.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.DepositResult;
import com.cryptoexchange.wallet.dto.TransactionResponse;
import com.cryptoexchange.wallet.exception.GlobalExceptionHandler;
import com.cryptoexchange.wallet.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.wallet.security.InternalAuthenticationFilter;
import com.cryptoexchange.wallet.service.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Instant;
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
                new TransactionResponse(
                        UUID.randomUUID(),
                        testUserId,
                        "DEPOSIT",
                        "USDT",
                        new BigDecimal("10000.00000000"),
                        BigDecimal.ZERO,
                        "COMPLETED",
                        "tx-hash-1",
                        Instant.now(),
                        Instant.now());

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
    @DisplayName("POST /deposit should return 201 Created on idempotent replay")
    void deposit_idempotentReplay_returns201Created() throws Exception {
        DepositRequest request =
                new DepositRequest("USDT", new BigDecimal("10000.00000000"), "tx-hash-1");
        TransactionResponse txResponse =
                new TransactionResponse(
                        UUID.randomUUID(),
                        testUserId,
                        "DEPOSIT",
                        "USDT",
                        new BigDecimal("10000.00000000"),
                        BigDecimal.ZERO,
                        "COMPLETED",
                        "tx-hash-1",
                        Instant.now(),
                        Instant.now());

        when(walletService.deposit(eq(testUserId), any(DepositRequest.class)))
                .thenReturn(new DepositResult(txResponse, false));

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, testUserId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.transaction.id").value(txResponse.id().toString()))
                .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"));
    }

    @Test
    @DisplayName("POST /api/v1/wallet/deposit should also return 201 Created")
    void deposit_directPath_returns201Created() throws Exception {
        DepositRequest request = new DepositRequest("BTC", new BigDecimal("0.50000000"), null);
        TransactionResponse txResponse =
                new TransactionResponse(
                        UUID.randomUUID(),
                        testUserId,
                        "DEPOSIT",
                        "BTC",
                        new BigDecimal("0.50000000"),
                        BigDecimal.ZERO,
                        "COMPLETED",
                        null,
                        Instant.now(),
                        Instant.now());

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
}
