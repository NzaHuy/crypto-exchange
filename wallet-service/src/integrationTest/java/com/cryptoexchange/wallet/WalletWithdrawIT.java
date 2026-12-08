package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.cryptoexchange.wallet.dto.WithdrawRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end integration test verifying the POST /withdraw and /api/v1/wallet/withdraw endpoints.
 *
 * <p>Audits database mutations across balances, append-only ledger entries, and user transactions
 * against PostgreSQL 16.
 */
@AutoConfigureMockMvc
class WalletWithdrawIT extends AbstractWalletIT {

    private static final String USDT = "USDT";
    private static final String BTC = "BTC";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "IT-01: Deposit -> partial withdraw -> verify balance & WITHDRAWAL ledger -> withdraw too much -> 400")
    void it01_depositPartialWithdrawAndInsufficientBalance() throws Exception {
        UUID userId = UUID.randomUUID();

        // 1. Deposit 1000 USDT
        mockMvc.perform(
                        post("/api/v1/wallet/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("1000.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        // 2. Withdraw 350.25 USDT
        MvcResult withdrawResult =
                mockMvc.perform(
                                post("/api/v1/wallet/withdraw")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                objectMapper.writeValueAsString(
                                                        new WithdrawRequest(
                                                                USDT,
                                                                new BigDecimal("350.25000000")))))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.transaction.userId").value(userId.toString()))
                        .andExpect(jsonPath("$.data.transaction.type").value("WITHDRAWAL"))
                        .andExpect(jsonPath("$.data.transaction.asset").value(USDT))
                        .andExpect(jsonPath("$.data.transaction.amount").value("350.25000000"))
                        .andExpect(jsonPath("$.data.transaction.fee").value("0.00000000"))
                        .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"))
                        .andReturn();

        JsonNode root = objectMapper.readTree(withdrawResult.getResponse().getContentAsString());
        UUID transactionId =
                UUID.fromString(root.path("data").path("transaction").path("id").asText());

        // Verify updated balance: 1000 - 350.25 = 649.75
        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked, version FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("649.75000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("0.00000000");

        // Verify WITHDRAWAL ledger_entry (DEBIT, balance_after = 649.75)
        Map<String, Object> ledgerRow =
                jdbcTemplate.queryForMap(
                        "SELECT entry_type, amount, direction, balance_after, locked_after, source_type, source_id "
                                + "FROM ledger_entries WHERE user_id = ? AND entry_type = 'WITHDRAWAL'",
                        userId);
        assertThat(ledgerRow.get("entry_type")).isEqualTo("WITHDRAWAL");
        assertThat(ledgerRow.get("direction")).isEqualTo("DEBIT");
        assertThat((BigDecimal) ledgerRow.get("amount")).isEqualByComparingTo("350.25000000");
        assertThat((BigDecimal) ledgerRow.get("balance_after"))
                .isEqualByComparingTo("649.75000000");
        assertThat((BigDecimal) ledgerRow.get("locked_after")).isEqualByComparingTo("0.00000000");
        assertThat(ledgerRow.get("source_type")).isEqualTo("TRANSACTION");
        assertThat(ledgerRow.get("source_id")).isEqualTo(transactionId.toString());

        // Verify user-facing transaction row
        Map<String, Object> txRow =
                jdbcTemplate.queryForMap(
                        "SELECT type, asset, amount, fee, status FROM transactions WHERE id = ?",
                        transactionId);
        assertThat(txRow.get("type")).isEqualTo("WITHDRAWAL");
        assertThat(txRow.get("asset")).isEqualTo(USDT);
        assertThat((BigDecimal) txRow.get("amount")).isEqualByComparingTo("350.25000000");
        assertThat((BigDecimal) txRow.get("fee")).isEqualByComparingTo("0.00000000");
        assertThat(txRow.get("status")).isEqualTo("COMPLETED");

        // 3. Attempt to withdraw 700 USDT (> 649.75 available) -> 400 INSUFFICIENT_BALANCE
        mockMvc.perform(
                        post("/api/v1/wallet/withdraw")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new WithdrawRequest(
                                                        USDT, new BigDecimal("700.00000000")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        // Verify balance remained untouched at 649.75
        BigDecimal finalAvailable =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(finalAvailable).isEqualByComparingTo("649.75000000");
    }

    @Test
    @DisplayName("IT-02: Withdraw for asset with no balance row returns 400 INSUFFICIENT_BALANCE")
    void it02_withdrawMissingBalance_returns400() throws Exception {
        UUID userId = UUID.randomUUID();

        mockMvc.perform(
                        post("/withdraw")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new WithdrawRequest(
                                                        BTC, new BigDecimal("0.50000000")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
    }

    @Test
    @DisplayName(
            "IT-03: Idempotency-Key replays original 200 OK without double debit and rejects mismatched payload with 409")
    void it03_idempotencyKeyReplayAndMismatch() throws Exception {
        UUID userId = UUID.randomUUID();
        String idempotencyKey = "withdraw-req-" + UUID.randomUUID();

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

        WithdrawRequest withdrawRequest = new WithdrawRequest(USDT, new BigDecimal("100.00000000"));

        // First withdrawal -> 201 Created
        MvcResult firstResult =
                mockMvc.perform(
                                post("/api/v1/wallet/withdraw")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .header("Idempotency-Key", idempotencyKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(withdrawRequest)))
                        .andExpect(status().isCreated())
                        .andReturn();

        String firstTxId =
                objectMapper
                        .readTree(firstResult.getResponse().getContentAsString())
                        .path("data")
                        .path("transaction")
                        .path("id")
                        .asText();

        // Replay with same key & payload -> 200 OK with same transaction ID
        MvcResult replayResult =
                mockMvc.perform(
                                post("/api/v1/wallet/withdraw")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .header("Idempotency-Key", idempotencyKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(withdrawRequest)))
                        .andExpect(status().isOk())
                        .andReturn();

        String replayTxId =
                objectMapper
                        .readTree(replayResult.getResponse().getContentAsString())
                        .path("data")
                        .path("transaction")
                        .path("id")
                        .asText();
        assertThat(replayTxId).isEqualTo(firstTxId);

        // Replay with same key but different amount -> 409 DUPLICATE_RESOURCE
        mockMvc.perform(
                        post("/api/v1/wallet/withdraw")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .header("Idempotency-Key", idempotencyKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new WithdrawRequest(
                                                        USDT, new BigDecimal("200.00000000")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

        // Balance must be 400 (debited only once)
        BigDecimal available =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(available).isEqualByComparingTo("400.00000000");
    }

    @Test
    @DisplayName(
            "IT-04: Concurrent withdrawals exceeding balance allow only one to succeed without negative balance")
    void it04_concurrentWithdrawals_preventOverdraft() throws Exception {
        UUID userId = UUID.randomUUID();

        // Deposit 100 USDT
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("100.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);
        String body =
                objectMapper.writeValueAsString(
                        new WithdrawRequest(USDT, new BigDecimal("80.00000000")));

        CompletableFuture<Void> t1 =
                CompletableFuture.runAsync(
                        () -> {
                            try {
                                startLatch.await();
                                int status =
                                        mockMvc.perform(
                                                        post("/api/v1/wallet/withdraw")
                                                                .header(
                                                                        HeaderConstants.X_USER_ID,
                                                                        userId.toString())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(body))
                                                .andReturn()
                                                .getResponse()
                                                .getStatus();
                                if (status == 201) {
                                    createdCount.incrementAndGet();
                                } else if (status == 400) {
                                    rejectedCount.incrementAndGet();
                                }
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        });

        CompletableFuture<Void> t2 =
                CompletableFuture.runAsync(
                        () -> {
                            try {
                                startLatch.await();
                                int status =
                                        mockMvc.perform(
                                                        post("/api/v1/wallet/withdraw")
                                                                .header(
                                                                        HeaderConstants.X_USER_ID,
                                                                        userId.toString())
                                                                .contentType(
                                                                        MediaType.APPLICATION_JSON)
                                                                .content(body))
                                                .andReturn()
                                                .getResponse()
                                                .getStatus();
                                if (status == 201) {
                                    createdCount.incrementAndGet();
                                } else if (status == 400) {
                                    rejectedCount.incrementAndGet();
                                }
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        });

        startLatch.countDown();
        CompletableFuture.allOf(t1, t2).join();

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(rejectedCount.get()).isEqualTo(1);

        BigDecimal available =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(available).isEqualByComparingTo("20.00000000");
    }
}
