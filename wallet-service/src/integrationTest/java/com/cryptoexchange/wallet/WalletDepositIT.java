package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.wallet.dto.DepositRequest;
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
 * End-to-end integration test verifying the POST /deposit and /api/v1/wallet/deposit endpoints.
 *
 * <p>Audits database mutations across balances, append-only ledger entries, and user transactions
 * against PostgreSQL 16.
 */
@AutoConfigureMockMvc
class WalletDepositIT extends AbstractWalletIT {

    private static final String USDT = "USDT";
    private static final String BTC = "BTC";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "IT-01: Deposit 10,000 USDT creates balance, ledger CREDIT entry, and transaction row")
    void it01_deposit10000Usdt_createsBalanceAndLedgerEntry() throws Exception {
        UUID userId = UUID.randomUUID();
        DepositRequest request = new DepositRequest(USDT, new BigDecimal("10000.00000000"), null);

        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/wallet/deposit")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(request)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.transaction.userId").value(userId.toString()))
                        .andExpect(jsonPath("$.data.transaction.type").value("DEPOSIT"))
                        .andExpect(jsonPath("$.data.transaction.asset").value(USDT))
                        .andExpect(jsonPath("$.data.transaction.amount").value("10000.00000000"))
                        .andExpect(jsonPath("$.data.transaction.fee").value("0.00000000"))
                        .andExpect(jsonPath("$.data.transaction.status").value("COMPLETED"))
                        .andExpect(jsonPath("$.data.transaction.txHash").value(nullValue()))
                        .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        UUID transactionId =
                UUID.fromString(root.path("data").path("transaction").path("id").asText());

        // 1. Verify balances table state
        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked, version FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("10000.00000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("0.00000000");

        // 2. Verify ledger_entries table state
        Map<String, Object> ledgerRow =
                jdbcTemplate.queryForMap(
                        "SELECT entry_type, amount, direction, balance_after, locked_after, source_type, source_id "
                                + "FROM ledger_entries WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat(ledgerRow.get("entry_type")).isEqualTo("DEPOSIT");
        assertThat(ledgerRow.get("direction")).isEqualTo("CREDIT");
        assertThat((BigDecimal) ledgerRow.get("amount")).isEqualByComparingTo("10000.00000000");
        assertThat((BigDecimal) ledgerRow.get("balance_after"))
                .isEqualByComparingTo("10000.00000000");
        assertThat((BigDecimal) ledgerRow.get("locked_after")).isEqualByComparingTo("0.00000000");
        assertThat(ledgerRow.get("source_type")).isEqualTo("TRANSACTION");
        assertThat(ledgerRow.get("source_id")).isEqualTo(transactionId.toString());

        // 3. Verify transactions table state
        Map<String, Object> txRow =
                jdbcTemplate.queryForMap(
                        "SELECT type, asset, amount, fee, status, tx_hash FROM transactions WHERE id = ?",
                        transactionId);
        assertThat(txRow.get("type")).isEqualTo("DEPOSIT");
        assertThat(txRow.get("asset")).isEqualTo(USDT);
        assertThat((BigDecimal) txRow.get("amount")).isEqualByComparingTo("10000.00000000");
        assertThat((BigDecimal) txRow.get("fee")).isEqualByComparingTo("0.00000000");
        assertThat(txRow.get("status")).isEqualTo("COMPLETED");
        assertThat(txRow.get("tx_hash")).isNull();
    }

    @Test
    @DisplayName(
            "IT-02: Sequential deposits accumulate available balance and append snapshot ledger entries")
    void it02_sequentialDeposits_accumulateAvailableBalance() throws Exception {
        UUID userId = UUID.randomUUID();

        // Deposit 1: 10,000 USDT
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

        // Deposit 2: 5,000 USDT
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("5000.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        // Verify balance accumulated to 15,000
        BigDecimal available =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(available).isEqualByComparingTo("15000.00000000");

        // Verify 2 ledger entries created with correct sequential balance_after snapshots
        Integer ledgerCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE user_id = ? AND asset = ?",
                        Integer.class,
                        userId,
                        USDT);
        assertThat(ledgerCount).isEqualTo(2);

        BigDecimal latestBalanceAfter =
                jdbcTemplate.queryForObject(
                        "SELECT balance_after FROM ledger_entries WHERE user_id = ? AND asset = ? ORDER BY created_at DESC LIMIT 1",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(latestBalanceAfter).isEqualByComparingTo("15000.00000000");
    }

    @Test
    @DisplayName(
            "IT-03: Idempotent deposit with identical txHash prevents duplicate credit and ledger entry")
    void it03_idempotentDeposit_preventsDuplicateCredit() throws Exception {
        UUID userId = UUID.randomUUID();
        String txHash = "0xunique-blockchain-deposit-hash-999";
        DepositRequest request = new DepositRequest(BTC, new BigDecimal("2.50000000"), txHash);

        // First deposit invocation
        MvcResult firstResult =
                mockMvc.perform(
                                post("/deposit")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(request)))
                        .andExpect(status().isCreated())
                        .andReturn();

        // Second idempotent invocation with identical txHash
        MvcResult secondResult =
                mockMvc.perform(
                                post("/deposit")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(request)))
                        .andExpect(status().isOk())
                        .andReturn();

        JsonNode firstNode = objectMapper.readTree(firstResult.getResponse().getContentAsString());
        JsonNode secondNode =
                objectMapper.readTree(secondResult.getResponse().getContentAsString());

        // Same transaction ID returned
        assertThat(secondNode.path("data").path("transaction").path("id").asText())
                .isEqualTo(firstNode.path("data").path("transaction").path("id").asText());

        // Balance credited ONLY ONCE: 2.50000000 (not 5.0)
        BigDecimal available =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        BTC);
        assertThat(available).isEqualByComparingTo("2.50000000");

        // Exactly 1 ledger entry and 1 transaction in DB
        Integer ledgerCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE user_id = ? AND asset = ?",
                        Integer.class,
                        userId,
                        BTC);
        assertThat(ledgerCount).isEqualTo(1);

        Integer txCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM transactions WHERE user_id = ?",
                        Integer.class,
                        userId);
        assertThat(txCount).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "IT-04: Concurrent deposits by 10 threads execute with zero race conditions or duplicate key errors")
    void it04_concurrentDeposits_executeSafelyUnderRaceCondition() throws Exception {
        UUID userId = UUID.randomUUID();
        int totalThreads = 10;
        BigDecimal amountPerThread = new BigDecimal("100.00000000"); // 10 * 100 = 1,000 USDT

        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCounter = new AtomicInteger(0);

        CompletableFuture<?>[] futures = new CompletableFuture<?>[totalThreads];
        for (int i = 0; i < totalThreads; i++) {
            futures[i] =
                    CompletableFuture.runAsync(
                            () -> {
                                try {
                                    startLatch.await();
                                    DepositRequest req =
                                            new DepositRequest(USDT, amountPerThread, null);
                                    mockMvc.perform(
                                                    post("/deposit")
                                                            .header(
                                                                    HeaderConstants.X_USER_ID,
                                                                    userId.toString())
                                                            .contentType(MediaType.APPLICATION_JSON)
                                                            .content(
                                                                    objectMapper.writeValueAsString(
                                                                            req)))
                                            .andExpect(status().isCreated());
                                    successCounter.incrementAndGet();
                                } catch (Exception e) {
                                    throw new IllegalStateException("Concurrent deposit failed", e);
                                }
                            });
        }

        startLatch.countDown();
        CompletableFuture.allOf(futures).join();

        assertThat(successCounter.get()).isEqualTo(totalThreads);

        // Final available balance must be exactly 10 * 100 = 1000.00000000
        BigDecimal finalBalance =
                jdbcTemplate.queryForObject(
                        "SELECT available FROM balances WHERE user_id = ? AND asset = ?",
                        BigDecimal.class,
                        userId,
                        USDT);
        assertThat(finalBalance).isEqualByComparingTo("1000.00000000");

        // Exactly 10 ledger entries
        Integer ledgerCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM ledger_entries WHERE user_id = ? AND asset = ?",
                        Integer.class,
                        userId,
                        USDT);
        assertThat(ledgerCount).isEqualTo(totalThreads);
    }

    @Test
    @DisplayName("IT-05: Missing or invalid authentication returns HTTP 401")
    void it05_unauthorizedRequests_return401() throws Exception {
        DepositRequest request = new DepositRequest(USDT, BigDecimal.TEN, null);

        // 1. Missing X-User-Id header -> 401 UNAUTHORIZED
        mockMvc.perform(
                        post("/deposit")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // 2. Malformed X-User-Id header -> 401 TOKEN_INVALID
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, "malformed-user-id")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("IT-06: Invalid asset or excessive scale amount returns HTTP 400")
    void it06_invalidInputs_return400() throws Exception {
        UUID userId = UUID.randomUUID();

        // 1. Unsupported asset -> 400 INVALID_INPUT
        DepositRequest req1 = new DepositRequest("XYZ_COIN", BigDecimal.TEN, null);
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        // 2. Excessive decimal places (> 8) -> 400 INVALID_AMOUNT
        DepositRequest req2 = new DepositRequest(USDT, new BigDecimal("10.123456789"), null);
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req2)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
    }

    @Test
    @DisplayName(
            "IT-07: Deposit with txHash already processed for another account returns HTTP 409 Conflict")
    void it07_duplicateTxHashDifferentUser_returns409Conflict() throws Exception {
        UUID user1 = UUID.randomUUID();
        UUID user2 = UUID.randomUUID();
        String sharedTxHash = "0xblockchain-shared-txhash-12345";
        DepositRequest req1 =
                new DepositRequest(USDT, new BigDecimal("100.00000000"), sharedTxHash);
        DepositRequest req2 =
                new DepositRequest(USDT, new BigDecimal("200.00000000"), sharedTxHash);

        // User 1 deposits successfully -> 201 Created
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, user1.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isCreated());

        // User 2 tries to reuse the same txHash -> 409 Conflict
        mockMvc.perform(
                        post("/deposit")
                                .header(HeaderConstants.X_USER_ID, user2.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

        // Verify user 2 has no balance record
        Integer user2BalanceCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM balances WHERE user_id = ?", Integer.class, user2);
        assertThat(user2BalanceCount).isEqualTo(0);
    }
}
