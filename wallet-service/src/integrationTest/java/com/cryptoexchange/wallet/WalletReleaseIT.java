package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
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
 * End-to-end integration test verifying {@code POST /internal/v1/wallets/release}, originating
 * {@code HOLD_PLACE} validation, order-scoped idempotency, optimistic locking retries under
 * concurrency, and {@code HOLD_RELEASE} ledger integrity against PostgreSQL 16.
 */
@AutoConfigureMockMvc
class WalletReleaseIT extends AbstractWalletIT {

    private static final String USDT = "USDT";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "IT-01: Deposit -> reserve -> release -> verify balance restored to original and HOLD_RELEASE recorded")
    void it01_depositReserveRelease_restoresOriginalBalanceAndRecordsHoldRelease()
            throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        // 1. Deposit 1000 USDT
        deposit(userId, USDT, new BigDecimal("1000.00000000"));

        // 2. Reserve 250.50 USDT
        reserve(userId, orderId, USDT, new BigDecimal("250.50000000"));

        // 3. Release 250.50 USDT via internal endpoint (no X-User-Id header)
        ReleaseBalanceRequest releaseRequest =
                new ReleaseBalanceRequest(userId, orderId, USDT, new BigDecimal("250.50000000"));

        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(releaseRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId.toString()))
                .andExpect(jsonPath("$.data.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.data.asset").value(USDT))
                .andExpect(jsonPath("$.data.releasedAmount").value("250.50000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("1000.00000000"));

        // 4. Verify balances table restored to original
        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked, version FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("1000.00000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("0.00000000");
        assertThat(((Number) balanceRow.get("version")).longValue()).isEqualTo(2L);

        // 5. Verify HOLD_RELEASE ledger entry
        Map<String, Object> ledgerRow =
                jdbcTemplate.queryForMap(
                        "SELECT entry_type, amount, direction, balance_after, locked_after, source_type, source_id "
                                + "FROM ledger_entries WHERE user_id = ? AND entry_type = 'HOLD_RELEASE'",
                        userId);
        assertThat(ledgerRow.get("entry_type")).isEqualTo("HOLD_RELEASE");
        assertThat(ledgerRow.get("direction")).isEqualTo("CREDIT");
        assertThat((BigDecimal) ledgerRow.get("amount")).isEqualByComparingTo("250.50000000");
        assertThat((BigDecimal) ledgerRow.get("balance_after"))
                .isEqualByComparingTo("1000.00000000");
        assertThat((BigDecimal) ledgerRow.get("locked_after")).isEqualByComparingTo("0.00000000");
        assertThat(ledgerRow.get("source_type")).isEqualTo("ORDER");
        assertThat(ledgerRow.get("source_id")).isEqualTo(orderId.toString());
    }

    @Test
    @DisplayName(
            "IT-02: Partial release and idempotent replay return original snapshot and reject mismatched payload with 409")
    void it02_partialReleaseAndIdempotentReplay() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId1 = UUID.randomUUID();
        UUID orderId2 = UUID.randomUUID();

        deposit(userId, USDT, new BigDecimal("1000.00000000"));
        reserve(userId, orderId1, USDT, new BigDecimal("400.00000000"));
        reserve(userId, orderId2, USDT, new BigDecimal("200.00000000"));
        // available = 400, locked = 600

        // Partial release of order 1 (150 USDT) -> available = 550, locked = 450
        ReleaseBalanceRequest release1 =
                new ReleaseBalanceRequest(userId, orderId1, USDT, new BigDecimal("150.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(release1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releasedAmount").value("150.00000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("550.00000000"));

        // Release order 2 (200 USDT) -> available = 750, locked = 250
        ReleaseBalanceRequest release2 =
                new ReleaseBalanceRequest(userId, orderId2, USDT, new BigDecimal("200.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(release2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.availableBalance").value("750.00000000"));

        // Replay order 1 -> returns original availableBalance snapshot (550.00000000)
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(release1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releasedAmount").value("150.00000000"))
                .andExpect(jsonPath("$.data.availableBalance").value("550.00000000"));

        // Replay order 1 with different amount -> 409 DUPLICATE_RESOURCE
        ReleaseBalanceRequest mismatchedRelease1 =
                new ReleaseBalanceRequest(userId, orderId1, USDT, new BigDecimal("250.00000000"));
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(mismatchedRelease1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

        // Verify live balance was not double-released
        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("750.00000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("250.00000000");
    }

    @Test
    @DisplayName(
            "IT-03: Strict originating HOLD_PLACE validation rejects unknown order, wrong user/asset, and excess amount")
    void it03_originatingHoldValidation() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        deposit(userId, USDT, new BigDecimal("1000.00000000"));
        reserve(userId, orderId, USDT, new BigDecimal("200.00000000"));

        // 1. Unknown orderId -> 404 RESOURCE_NOT_FOUND
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ReleaseBalanceRequest(
                                                        userId,
                                                        UUID.randomUUID(),
                                                        USDT,
                                                        new BigDecimal("50.00000000")))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // 2. Wrong userId -> 400 INVALID_INPUT
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ReleaseBalanceRequest(
                                                        otherUserId,
                                                        orderId,
                                                        USDT,
                                                        new BigDecimal("50.00000000")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        // 3. Wrong asset -> 400 INVALID_INPUT
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ReleaseBalanceRequest(
                                                        userId,
                                                        orderId,
                                                        "BTC",
                                                        new BigDecimal("50.00000000")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        // 4. Amount exceeds original HOLD_PLACE -> 400 INVALID_AMOUNT
        mockMvc.perform(
                        post("/internal/v1/wallets/release")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ReleaseBalanceRequest(
                                                        userId,
                                                        orderId,
                                                        USDT,
                                                        new BigDecimal("250.00000000")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
    }

    @Test
    @DisplayName(
            "IT-04: Concurrent releases across multiple orders and duplicate orderId retries preserve balance integrity")
    void it04_concurrentReleases_preserveBalanceIntegrity() throws Exception {
        UUID userId = UUID.randomUUID();
        deposit(userId, USDT, new BigDecimal("500.00000000"));

        List<UUID> orderIds = IntStream.range(0, 5).mapToObj(i -> UUID.randomUUID()).toList();
        for (UUID orderId : orderIds) {
            reserve(userId, orderId, USDT, new BigDecimal("100.00000000"));
        }

        // Fire 10 concurrent requests: 2 identical release requests per orderId
        int totalRequests = 10;
        CountDownLatch readyLatch = new CountDownLatch(totalRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger unexpectedStatusCount = new AtomicInteger(0);

        try (ExecutorService executor = Executors.newFixedThreadPool(totalRequests)) {
            List<CompletableFuture<Void>> futures =
                    IntStream.range(0, totalRequests)
                            .mapToObj(
                                    i ->
                                            CompletableFuture.runAsync(
                                                    () -> {
                                                        try {
                                                            UUID orderId = orderIds.get(i % 5);
                                                            ReleaseBalanceRequest req =
                                                                    new ReleaseBalanceRequest(
                                                                            userId,
                                                                            orderId,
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
                                                                                    post("/internal/v1/wallets/release")
                                                                                            .contentType(
                                                                                                    MediaType
                                                                                                            .APPLICATION_JSON)
                                                                                            .content(
                                                                                                    payload))
                                                                            .andReturn();
                                                            if (result.getResponse().getStatus()
                                                                    == 200) {
                                                                successCount.incrementAndGet();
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
        assertThat(successCount.get()).isEqualTo(10);

        Map<String, Object> balanceRow =
                jdbcTemplate.queryForMap(
                        "SELECT available, locked, version FROM balances WHERE user_id = ? AND asset = ?",
                        userId,
                        USDT);
        assertThat((BigDecimal) balanceRow.get("available")).isEqualByComparingTo("500.00000000");
        assertThat((BigDecimal) balanceRow.get("locked")).isEqualByComparingTo("0.00000000");
        assertThat(((Number) balanceRow.get("version")).longValue()).isEqualTo(10L);

        Integer releaseCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ledger_entries WHERE user_id = ? AND entry_type = 'HOLD_RELEASE'",
                        Integer.class,
                        userId);
        assertThat(releaseCount).isEqualTo(5);
    }

    private void deposit(UUID userId, String asset, BigDecimal amount) throws Exception {
        mockMvc.perform(
                        post("/api/v1/wallet/deposit")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new DepositRequest(asset, amount, null))))
                .andExpect(status().isCreated());
    }

    private void reserve(UUID userId, UUID orderId, String asset, BigDecimal amount)
            throws Exception {
        mockMvc.perform(
                        post("/internal/v1/wallets/reserve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        objectMapper.writeValueAsString(
                                                new ReserveBalanceRequest(
                                                        userId, orderId, asset, amount))))
                .andExpect(status().isOk());
    }
}
