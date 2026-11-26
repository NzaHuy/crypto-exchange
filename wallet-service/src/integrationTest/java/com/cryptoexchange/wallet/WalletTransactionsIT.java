package com.cryptoexchange.wallet;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.wallet.dto.DepositRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end integration test verifying GET /transactions and /api/v1/wallet/transactions
 * endpoints.
 *
 * <p>Audits keyset cursor-based pagination, tie-breaking on identical timestamps, filtering by type
 * and asset, tenant data isolation, and perimeter security enforcement against PostgreSQL 16.
 */
@AutoConfigureMockMvc
class WalletTransactionsIT extends AbstractWalletIT {

    private static final String USDT = "USDT";
    private static final String BTC = "BTC";
    private static final String ETH = "ETH";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "IT-01: Multi-page forward cursor navigation traversable without gaps or duplicates")
    void it01_multiPageCursorNavigation() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant baseTime = Instant.parse("2026-11-26T10:00:00.123456Z");

        // Seed 5 transactions with distinct timestamps (tx5 newest, tx1 oldest)
        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();
        UUID tx3 = UUID.randomUUID();
        UUID tx4 = UUID.randomUUID();
        UUID tx5 = UUID.randomUUID();

        seedTransaction(
                tx1, userId, "DEPOSIT", USDT, new BigDecimal("100"), baseTime.minusSeconds(40));
        seedTransaction(
                tx2, userId, "DEPOSIT", USDT, new BigDecimal("200"), baseTime.minusSeconds(30));
        seedTransaction(
                tx3, userId, "WITHDRAWAL", BTC, new BigDecimal("0.5"), baseTime.minusSeconds(20));
        seedTransaction(
                tx4, userId, "DEPOSIT", ETH, new BigDecimal("2"), baseTime.minusSeconds(10));
        seedTransaction(tx5, userId, "WITHDRAWAL", USDT, new BigDecimal("50"), baseTime);

        // --- Page 1 (limit=2): Expected tx5, tx4 ---
        MvcResult page1Result =
                mockMvc.perform(
                                get("/api/v1/wallet/transactions")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .param("limit", "2")
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.length()").value(2))
                        .andExpect(jsonPath("$.data[0].id").value(tx5.toString()))
                        .andExpect(jsonPath("$.data[1].id").value(tx4.toString()))
                        .andExpect(jsonPath("$.pagination.hasMore").value(true))
                        .andExpect(jsonPath("$.pagination.nextCursor").isNotEmpty())
                        .andReturn();

        JsonNode page1Node = objectMapper.readTree(page1Result.getResponse().getContentAsString());
        String cursor1 = page1Node.path("pagination").path("nextCursor").asText();

        // --- Page 2 (cursor1, limit=2): Expected tx3, tx2 ---
        MvcResult page2Result =
                mockMvc.perform(
                                get("/api/v1/wallet/transactions")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .param("cursor", cursor1)
                                        .param("limit", "2")
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.length()").value(2))
                        .andExpect(jsonPath("$.data[0].id").value(tx3.toString()))
                        .andExpect(jsonPath("$.data[1].id").value(tx2.toString()))
                        .andExpect(jsonPath("$.pagination.hasMore").value(true))
                        .andExpect(jsonPath("$.pagination.nextCursor").isNotEmpty())
                        .andReturn();

        JsonNode page2Node = objectMapper.readTree(page2Result.getResponse().getContentAsString());
        String cursor2 = page2Node.path("pagination").path("nextCursor").asText();

        // --- Page 3 (cursor2, limit=2): Expected tx1 (last item) ---
        mockMvc.perform(
                        get("/api/v1/wallet/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("cursor", cursor2)
                                .param("limit", "2")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tx1.toString()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").isEmpty());
    }

    @Test
    @DisplayName(
            "IT-02: Filter by transaction type (DEPOSIT vs WITHDRAWAL) with case-insensitivity")
    void it02_filterByType() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();
        UUID tx3 = UUID.randomUUID();

        seedTransaction(tx1, userId, "DEPOSIT", USDT, new BigDecimal("100"), now.minusSeconds(20));
        seedTransaction(
                tx2, userId, "WITHDRAWAL", USDT, new BigDecimal("50"), now.minusSeconds(10));
        seedTransaction(tx3, userId, "DEPOSIT", BTC, new BigDecimal("1"), now);

        // Filter DEPOSIT: Expect tx3, tx1
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("type", "DEPOSIT")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(tx3.toString()))
                .andExpect(jsonPath("$.data[1].id").value(tx1.toString()));

        // Filter lowercase withdrawal: Expect tx2
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("type", "withdrawal")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tx2.toString()))
                .andExpect(jsonPath("$.data[0].type").value("WITHDRAWAL"));
    }

    @Test
    @DisplayName("IT-03: Filter by cryptocurrency asset with case-insensitivity")
    void it03_filterByAsset() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();
        UUID tx3 = UUID.randomUUID();

        seedTransaction(tx1, userId, "DEPOSIT", USDT, new BigDecimal("100"), now.minusSeconds(20));
        seedTransaction(tx2, userId, "DEPOSIT", BTC, new BigDecimal("0.5"), now.minusSeconds(10));
        seedTransaction(tx3, userId, "WITHDRAWAL", BTC, new BigDecimal("0.2"), now);

        // Filter BTC: Expect tx3, tx2
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("asset", "BTC")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(tx3.toString()))
                .andExpect(jsonPath("$.data[1].id").value(tx2.toString()));

        // Filter lowercase usdt: Expect tx1
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("asset", "usdt")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tx1.toString()))
                .andExpect(jsonPath("$.data[0].asset").value(USDT));
    }

    @Test
    @DisplayName("IT-04: Combined filter on both type and asset")
    void it04_filterByTypeAndAsset() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();
        UUID tx3 = UUID.randomUUID();
        UUID tx4 = UUID.randomUUID();

        seedTransaction(tx1, userId, "DEPOSIT", USDT, new BigDecimal("100"), now.minusSeconds(30));
        seedTransaction(
                tx2, userId, "WITHDRAWAL", USDT, new BigDecimal("50"), now.minusSeconds(20));
        seedTransaction(tx3, userId, "DEPOSIT", BTC, new BigDecimal("1"), now.minusSeconds(10));
        seedTransaction(tx4, userId, "DEPOSIT", USDT, new BigDecimal("200"), now);

        // Filter type=DEPOSIT and asset=USDT: Expect tx4, tx1
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("type", "DEPOSIT")
                                .param("asset", "USDT")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(tx4.toString()))
                .andExpect(jsonPath("$.data[1].id").value(tx1.toString()));
    }

    @Test
    @DisplayName(
            "IT-05: Tie-breaker on identical timestamps resolves deterministically without data loss")
    void it05_tieBreakerIdenticalTimestamps() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant exactTimestamp = Instant.parse("2026-11-26T15:30:00.654321Z");

        UUID idLow = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID idHigh = UUID.fromString("00000000-0000-0000-0000-000000000002");

        // Seed 2 transactions with identical timestamp
        seedTransaction(idLow, userId, "DEPOSIT", USDT, new BigDecimal("100"), exactTimestamp);
        seedTransaction(idHigh, userId, "DEPOSIT", USDT, new BigDecimal("200"), exactTimestamp);

        // Page 1 with limit=1: idHigh must come first (DESC tie-breaking on id)
        MvcResult page1Result =
                mockMvc.perform(
                                get("/transactions")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .param("limit", "1")
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.length()").value(1))
                        .andExpect(jsonPath("$.data[0].id").value(idHigh.toString()))
                        .andExpect(jsonPath("$.pagination.hasMore").value(true))
                        .andReturn();

        JsonNode page1Node = objectMapper.readTree(page1Result.getResponse().getContentAsString());
        String cursor = page1Node.path("pagination").path("nextCursor").asText();

        // Page 2 with cursor: idLow must be returned
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("cursor", cursor)
                                .param("limit", "1")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(idLow.toString()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @Test
    @DisplayName("IT-06: User with no transactions returns 200 OK with empty array []")
    void it06_emptyTransactions_returnsEmptyList() throws Exception {
        UUID newUserId = UUID.randomUUID();

        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, newUserId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").isEmpty());
    }

    @Test
    @DisplayName("IT-07: Canonical path /api/v1/wallet/transactions works identically")
    void it07_canonicalPathSupported() throws Exception {
        UUID userId = UUID.randomUUID();
        seedTransaction(
                UUID.randomUUID(), userId, "DEPOSIT", BTC, new BigDecimal("2.5"), Instant.now());

        mockMvc.perform(
                        get("/api/v1/wallet/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].asset").value("BTC"))
                .andExpect(jsonPath("$.data[0].amount").value("2.50000000"));
    }

    @Test
    @DisplayName("IT-08: Tenant isolation ensures User A cannot view User B transactions")
    void it08_tenantIsolation() throws Exception {
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        UUID txA = UUID.randomUUID();
        UUID txB = UUID.randomUUID();

        seedTransaction(txA, userA, "DEPOSIT", USDT, new BigDecimal("100"), now);
        seedTransaction(txB, userB, "DEPOSIT", BTC, new BigDecimal("5"), now);

        // User A queries: must see txA, never txB
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userA.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(txA.toString()))
                .andExpect(jsonPath("$.data[0].asset").value(USDT));

        // User B queries: must see txB, never txA
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userB.toString())
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(txB.toString()))
                .andExpect(jsonPath("$.data[0].asset").value(BTC));
    }

    @Test
    @DisplayName("IT-09: Invalid inputs return HTTP 400 Bad Request with RFC 7807 problem details")
    void it09_invalidInputs_return400() throws Exception {
        UUID userId = UUID.randomUUID();

        // 1. Limit below 1
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("limit", "0")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Limit must be between 1 and 100"));

        // 2. Limit above 100
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("limit", "101")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        // 3. Unsupported asset
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("asset", "SHIB")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Unsupported asset: SHIB"));

        // 4. Invalid transaction type
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("type", "UNKNOWN_TYPE")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Invalid transaction type: UNKNOWN_TYPE"));

        // 5. Malformed cursor
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("cursor", "not-a-valid-base64-cursor!")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Invalid pagination cursor"));
    }

    @Test
    @DisplayName("IT-10: Unauthorized requests return HTTP 401")
    void it10_unauthorizedRequests_return401() throws Exception {
        // Missing X-User-Id
        mockMvc.perform(get("/transactions").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // Malformed X-User-Id
        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, "not-a-uuid")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("IT-11: Backward compatibility with timestamp-only cursor")
    void it11_backwardCompatibility_timestampOnlyCursor() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-26T12:00:00Z");

        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();

        seedTransaction(tx1, userId, "DEPOSIT", USDT, new BigDecimal("100"), now.minusSeconds(10));
        seedTransaction(tx2, userId, "DEPOSIT", USDT, new BigDecimal("200"), now);

        // Encode timestamp-only cursor pointing to 'now'
        String timestampOnlyCursor = CursorUtils.encode(now);

        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("cursor", timestampOnlyCursor)
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tx1.toString()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @Test
    @DisplayName("IT-12: Backward compatibility with legacy epoch millis composite cursor")
    void it12_backwardCompatibility_legacyEpochMillisCursor() throws Exception {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.ofEpochMilli(1700000000000L);

        UUID tx1 = UUID.randomUUID();
        UUID tx2 = UUID.randomUUID();

        seedTransaction(tx1, userId, "DEPOSIT", USDT, new BigDecimal("100"), now.minusSeconds(10));
        seedTransaction(tx2, userId, "DEPOSIT", USDT, new BigDecimal("200"), now);

        // Legacy epoch millis composite cursor: "<millis>_<uuid>" Base64 URL encoded
        String legacyRaw = now.toEpochMilli() + "_" + tx2;
        String legacyCursor =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(legacyRaw.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(
                        get("/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("cursor", legacyCursor)
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(tx1.toString()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @Test
    @DisplayName(
            "IT-13: Full lifecycle: create multiple deposits via API -> paginate -> verify cursor navigation")
    void it13_depositLifecycleAndCursorNavigation() throws Exception {
        UUID userId = UUID.randomUUID();

        // 1. Create 3 deposits via deposit endpoint
        for (int i = 1; i <= 3; i++) {
            DepositRequest depositReq =
                    new DepositRequest(
                            USDT,
                            new BigDecimal(i * 100),
                            "tx-hash-lifecycle-" + i + "-" + UUID.randomUUID());
            mockMvc.perform(
                            post("/api/v1/wallet/deposit")
                                    .header(HeaderConstants.X_USER_ID, userId.toString())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(depositReq)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.transaction.asset").value(USDT));
        }

        // 2. Fetch page 1 with limit=2 from /api/v1/wallet/transactions
        MvcResult page1Result =
                mockMvc.perform(
                                get("/api/v1/wallet/transactions")
                                        .header(HeaderConstants.X_USER_ID, userId.toString())
                                        .param("limit", "2")
                                        .accept(MediaType.APPLICATION_JSON))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.length()").value(2))
                        .andExpect(jsonPath("$.pagination.hasMore").value(true))
                        .andExpect(jsonPath("$.pagination.nextCursor").isNotEmpty())
                        .andReturn();

        JsonNode page1Node = objectMapper.readTree(page1Result.getResponse().getContentAsString());
        String nextCursor = page1Node.path("pagination").path("nextCursor").asText();

        // 3. Fetch page 2 using nextCursor
        mockMvc.perform(
                        get("/api/v1/wallet/transactions")
                                .header(HeaderConstants.X_USER_ID, userId.toString())
                                .param("cursor", nextCursor)
                                .param("limit", "2")
                                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").isEmpty());
    }

    private void seedTransaction(
            UUID id, UUID userId, String type, String asset, BigDecimal amount, Instant createdAt) {
        seedTransaction(
                id, userId, type, asset, amount, BigDecimal.ZERO, "COMPLETED", null, createdAt);
    }

    private void seedTransaction(
            UUID id,
            UUID userId,
            String type,
            String asset,
            BigDecimal amount,
            BigDecimal fee,
            String status,
            String txHash,
            Instant createdAt) {
        jdbcTemplate.update(
                "INSERT INTO transactions (id, user_id, type, asset, amount, fee, status, tx_hash, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id,
                userId,
                type,
                asset,
                amount,
                fee,
                status,
                txHash,
                Timestamp.from(createdAt),
                Timestamp.from(createdAt));
    }
}
