package com.cryptoexchange.wallet;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * End-to-end integration test verifying GET /balances and /api/v1/wallet/balances endpoints.
 *
 * <p>Audits multi-asset balances, alphabetical ordering, zero-balance filtering, locked-only
 * balances, and security perimeter enforcement against PostgreSQL 16.
 */
@AutoConfigureMockMvc
class WalletBalanceIT extends AbstractWalletIT {

    private static final String USDT = "USDT";
    private static final String BTC = "BTC";
    private static final String ETH = "ETH";
    private static final String SOL = "SOL";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "IT-01: Deposit two assets -> GET /balances returns both ordered alphabetically with 8-decimal strings")
    void it01_depositTwoAssets_getBalancesReturnsBothOrderedAlphabetically() throws Exception {
        UUID userId = UUID.randomUUID();

        // Deposit 10,000 USDT
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("10000.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        // Deposit 0.5 BTC
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        BTC, new BigDecimal("0.50000000"), null))))
                .andExpect(status().isCreated());

        // Query balances: BTC must precede USDT alphabetically
        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].asset").value(BTC))
                .andExpect(jsonPath("$.data[0].available").value("0.50000000"))
                .andExpect(jsonPath("$.data[0].locked").value("0.00000000"))
                .andExpect(jsonPath("$.data[0].total").value("0.50000000"))
                .andExpect(jsonPath("$.data[1].asset").value(USDT))
                .andExpect(jsonPath("$.data[1].available").value("10000.00000000"))
                .andExpect(jsonPath("$.data[1].locked").value("0.00000000"))
                .andExpect(jsonPath("$.data[1].total").value("10000.00000000"));
    }

    @Test
    @DisplayName("IT-02: Zero-balance asset (available=0, locked=0) is excluded from GET /balances")
    void it02_zeroBalanceAsset_excludedFromResults() throws Exception {
        UUID userId = UUID.randomUUID();

        // Insert zero balance row directly
        jdbcTemplate.update(
                "INSERT INTO balances (id, user_id, asset, available, locked, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 0, 0, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                userId,
                ETH);

        // Deposit USDT to give the user a non-zero asset
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("500.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        // Verify only USDT is returned; ETH with 0 available and 0 locked must be excluded
        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].asset").value(USDT))
                .andExpect(jsonPath("$.data[0].available").value("500.00000000"))
                .andExpect(jsonPath("$.data[0].total").value("500.00000000"));
    }

    @Test
    @DisplayName(
            "IT-03: Asset with locked > 0 but available = 0 is included with correct total amount")
    void it03_lockedBalanceOnly_includedInResults() throws Exception {
        UUID userId = UUID.randomUUID();

        // Insert balance row with locked balance (e.g. resting open order)
        jdbcTemplate.update(
                "INSERT INTO balances (id, user_id, asset, available, locked, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 0, ?, 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                UUID.randomUUID(),
                userId,
                SOL,
                new BigDecimal("1.50000000"));

        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].asset").value(SOL))
                .andExpect(jsonPath("$.data[0].available").value("0.00000000"))
                .andExpect(jsonPath("$.data[0].locked").value("1.50000000"))
                .andExpect(jsonPath("$.data[0].total").value("1.50000000"));
    }

    @Test
    @DisplayName("IT-04: User with no balances returns 200 OK with empty array []")
    void it04_newUserNoBalances_returnsEmptyList() throws Exception {
        UUID newUserId = UUID.randomUUID();

        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, newUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @DisplayName("IT-05: Direct canonical path /api/v1/wallet/balances returns 200 OK")
    void it05_canonicalPath_supported() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        BTC, new BigDecimal("1.25000000"), null))))
                .andExpect(status().isCreated());

        mockMvc.perform(
                        get("/api/v1/wallet/balances")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].asset").value(BTC))
                .andExpect(jsonPath("$.data[0].available").value("1.25000000"))
                .andExpect(jsonPath("$.data[0].total").value("1.25000000"));
    }

    @Test
    @DisplayName("IT-06: Unauthorized requests (missing or invalid header) return HTTP 401")
    void it06_unauthorizedRequests_return401() throws Exception {
        // 1. Missing X-User-Id header -> 401 UNAUTHORIZED
        mockMvc.perform(get("/balances").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // 2. Malformed X-User-Id header -> 401 TOKEN_INVALID
        mockMvc.perform(
                        get("/balances")
                                .header(HeaderConstants.X_USER_ID, "not-a-valid-uuid")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName(
            "IT-07: Deposit asset -> GET /balances/{asset} returns 200 OK with correct 8-decimal strings")
    void it07_depositAsset_getSingleBalanceReturns200Ok() throws Exception {
        UUID userId = UUID.randomUUID();

        // Deposit 1.75 BTC
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        BTC, new BigDecimal("1.75000000"), null))))
                .andExpect(status().isCreated());

        mockMvc.perform(
                        get("/balances/" + BTC)
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.asset").value(BTC))
                .andExpect(jsonPath("$.data.available").value("1.75000000"))
                .andExpect(jsonPath("$.data.locked").value("0.00000000"))
                .andExpect(jsonPath("$.data.total").value("1.75000000"));
    }

    @Test
    @DisplayName("IT-08: Query supported asset with no balance record returns 404 WALLET_NOT_FOUND")
    void it08_nonExistentAssetBalance_returns404WalletNotFound() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        get("/balances/" + ETH)
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Wallet balance not found for asset: ETH"));
    }

    @Test
    @DisplayName("IT-09: Lowercase asset symbol in path is normalized and returns 200 OK")
    void it09_caseInsensitiveAndTrim_returns200Ok() throws Exception {
        UUID userId = UUID.randomUUID();

        // Deposit 500 USDT
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("500.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        // Query with lowercase 'usdt'
        mockMvc.perform(
                        get("/balances/usdt")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.asset").value(USDT))
                .andExpect(jsonPath("$.data.available").value("500.00000000"))
                .andExpect(jsonPath("$.data.total").value("500.00000000"));
    }

    @Test
    @DisplayName("IT-10: Query unsupported asset returns 400 INVALID_INPUT")
    void it10_unsupportedAsset_returns400InvalidInput() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        get("/balances/DOGE")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Unsupported asset: DOGE"));
    }

    @Test
    @DisplayName("IT-11: Direct canonical path /api/v1/wallet/balances/{asset} returns 200 OK")
    void it11_canonicalPathSingleBalance_returns200Ok() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        SOL, new BigDecimal("12.34000000"), null))))
                .andExpect(status().isCreated());

        mockMvc.perform(
                        get("/api/v1/wallet/balances/" + SOL)
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.asset").value(SOL))
                .andExpect(jsonPath("$.data.available").value("12.34000000"))
                .andExpect(jsonPath("$.data.total").value("12.34000000"));
    }

    @Test
    @DisplayName(
            "IT-12: Single balance unauthorized requests (missing or invalid header) return HTTP 401")
    void it12_unauthorizedSingleBalance_return401() throws Exception {
        // Missing header -> 401 UNAUTHORIZED
        mockMvc.perform(get("/balances/BTC").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // Malformed header -> 401 TOKEN_INVALID
        mockMvc.perform(
                        get("/balances/BTC")
                                .header(HeaderConstants.X_USER_ID, "malformed-uuid")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }
}
