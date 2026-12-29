package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end integration test verifying {@code POST /internal/v1/wallets/reserve}, optimistic
 * locking retries under concurrency, order-scoped idempotency, and {@code HOLD_PLACE} ledger
 * integrity against PostgreSQL 16.
 */
@AutoConfigureMockMvc
class WalletReserveIT extends AbstractWalletIT {

    private static final String USDT = "USDT";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "IT-01: Deposit -> reserve -> verify available decreased, locked increased, HOLD_PLACE recorded -> insufficient returns 400")
    void it01_depositThenReserve_updatesBalancesAndRecordsHoldPlace() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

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

        // 2. Reserve 250.50 USDT via internal endpoint (no X-User-Id header)
        ReserveBalanceRequest reserveRequest =
                new ReserveBalanceRequest(userId, orderId, USDT, new BigDecimal("250.50000000"));

        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(reserveRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId.toString()))
                .andExpect(jsonPath("$.data.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.data.asset").value(USDT))
                .andExpect(jsonPath("$.data.reservedAmount").value("250.50000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("749.50000000"));

        // 3. Verify balances table
        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked, version FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("749.50000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("250.50000000");
        assertThat(((Number) balanceRow.get("version")).longValue()).isEqualTo(1L);

        // 4. Verify HOLD_PLACE ledger entry
        Map<String, Object> ledgerRow =
                jdbcTemplate.queryForMap(
                        "SELECT entry_type, amount, direction, balance_after, locked_after, source_type, source_id "
                                + "FROM ledger_entries WHERE user_id = ? AND entry_type = 'HOLD_PLACE'",
                        userId);
        assertThat(ledgerRow.get("entry_type")).isEqualTo("HOLD_PLACE");
        assertThat(ledgerRow.get("direction")).isEqualTo("DEBIT");
        assertThat((BigDecimal) ledgerRow.get("amount")).isEqualByComparingTo("250.50000000");
        assertThat((BigDecimal) ledgerRow.get("balance_after"))
                .isEqualByComparingTo("749.50000000");
        assertThat((BigDecimal) ledgerRow.get("locked_after")).isEqualByComparingTo("250.50000000");
        assertThat(ledgerRow.get("source_type")).isEqualTo("ORDER");
        assertThat(ledgerRow.get("source_id")).isEqualTo(orderId.toString());

        // 5. Insufficient balance -> 400 INSUFFICIENT_BALANCE
        ReserveBalanceRequest overReserveRequest =
                new ReserveBalanceRequest(
                        userId, UUID.randomUUID(), USDT, new BigDecimal("800.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(overReserveRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));
    }

    @Test
    @DisplayName(
            "IT-02: Idempotent replay by orderId returns original balance_after snapshot and rejects mismatched payload with 409")
    void it02_idempotentReplayAndPayloadMismatch() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId1 = UUID.randomUUID();
        UUID orderId2 = UUID.randomUUID();

        // Deposit 1000 USDT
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

        // Reserve order 1 (200 USDT) -> available = 800
        ReserveBalanceRequest req1 =
                new ReserveBalanceRequest(userId, orderId1, USDT, new BigDecimal("200.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value("800.00000000"));

        // Reserve order 2 (300 USDT) -> available = 500
        ReserveBalanceRequest req2 =
                new ReserveBalanceRequest(userId, orderId2, USDT, new BigDecimal("300.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value("500.00000000"));

        // Replay order 1 -> returns original availableBalance snapshot (800.00000000)
        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reservedAmount").value("200.00000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("800.00000000"));

        // Replay order 1 with different amount -> 409 DUPLICATE_RESOURCE
        ReserveBalanceRequest mismatchedReq1 =
                new ReserveBalanceRequest(userId, orderId1, USDT, new BigDecimal("250.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(mismatchedReq1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

        // Verify live balance was not double-reserved
        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("500.00000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("500.00000000");
    }

    @Test
    @DisplayName(
            "IT-03: Concurrent reserves use optimistic locking retries and prevent overselling")
    void it03_concurrentReserves_preventOverselling() throws Exception {
        UUID userId = UUID.randomUUID();

        // Deposit 500 USDT
        mockMvc.perform(
                        post("/api/v1/wallet/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(
                                                        USDT,
                                                        new BigDecimal("500.00000000"),
                                                        null))))
                .andExpect(status().isCreated());

        int threadCount = 10;
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger insufficientCount = new AtomicInteger(0);
        AtomicInteger unexpectedStatusCount = new AtomicInteger(0);

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<CompletableFuture<Void>> futures =
                    IntStream.range(0, threadCount)
                            .mapToObj(
                                    i ->
                                            CompletableFuture.runAsync(
                                                    () -> {
                                                        try {
                                                            ReserveBalanceRequest req =
                                                                    new ReserveBalanceRequest(
                                                                            userId,
                                                                            UUID.randomUUID(),
                                                                            USDT,
                                                                            new BigDecimal(
                                                                                    "100.00000000"));
                                                            String payload =
                                                                    objectMapper.writeValueAsString(
                                                                            req);
                                                            readyLatch.countDown();
                                                            startLatch.await();

                                                            MvcResult result =
                                                                    mockMvc.perform(
                                                                                    post("/internal/v1/wallets/reserve")
                                                                                            .contentType(
                                                                                                    MediaType
                                                                                                            .APPLICATION_JSON)
                                                                                            .content(
                                                                                                    payload))
                                                                            .andReturn();
                                                            int statusCode =
                                                                    result.getResponse()
                                                                            .getStatus();
                                                            if (statusCode == 200) {
                                                                successCount.incrementAndGet();
                                                            } else if (statusCode == 400) {
                                                                insufficientCount.incrementAndGet();
                                                            } else {
                                                                unexpectedStatusCount
                                                                        .incrementAndGet();
                                                            }
                                                        } catch (Exception e) {
                                                            unexpectedStatusCount.incrementAndGet();
                                                        }
                                                    },
                                                    executor))
                            .toList();

            try {
                assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                startLatch.countDown();
            }
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .get(30, TimeUnit.SECONDS);
        }

        assertThat(unexpectedStatusCount.get()).isZero();
        assertThat(successCount.get()).isEqualTo(5);
        assertThat(insufficientCount.get()).isEqualTo(5);

        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked, version FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("0.00000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("500.00000000");
        assertThat(((Number) balanceRow.get("version")).longValue()).isEqualTo(5L);

        Integer holdCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ledger_entries WHERE user_id = ? AND entry_type = 'HOLD_PLACE'",
                        Integer.class,
                        userId);
        assertThat(holdCount).isEqualTo(5);
    }
}
