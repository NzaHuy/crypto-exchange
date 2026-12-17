package com.cryptoexchange.trading;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
@TestPropertySource(properties = "trading.kafka.consumer.auto-startup=false")
class OrderListIT extends AbstractTradingIT {

    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-01-01T00:00:00.123457Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    private final UUID owner = UUID.randomUUID();
    private final UUID otherUser = UUID.randomUUID();

    @AfterEach
    void removeFixtures() {
        jdbc.update("DELETE FROM orders WHERE user_id IN (?, ?)", owner, otherUser);
    }

    @Test
    void authenticatedUserWithNoOrdersReceivesAnEmptyPage() throws Exception {
        mockMvc.perform(orders(owner))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()));
    }

    @Test
    void defaultsToTwentyOrdersPerPage() throws Exception {
        for (int i = 0; i < 21; i++) {
            seed(UUID.randomUUID(), owner, "BTC_USDT", "NEW", TIME.plusSeconds(i));
        }

        mockMvc.perform(orders(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(20)))
                .andExpect(jsonPath("$.pagination.hasMore").value(true))
                .andExpect(jsonPath("$.pagination.nextCursor").isString());
    }

    @Test
    void requestRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void pagesStayOrderedAndOwnerScopedWhenTheCursorOrderLeavesTheFilter() throws Exception {
        UUID first = UUID.fromString("80000000-0000-4000-8000-000000000001");
        UUID sameTime = UUID.fromString("7fffffff-ffff-4fff-8000-000000000002");
        UUID older = UUID.randomUUID();
        UUID differentPair = UUID.randomUUID();
        UUID filled = UUID.randomUUID();
        UUID otherOrder = UUID.randomUUID();

        seed(first, owner, "BTC_USDT", "NEW", TIME);
        seed(sameTime, owner, "BTC_USDT", "PARTIALLY_FILLED", TIME);
        seed(older, owner, "BTC_USDT", "NEW", TIME.minusNanos(1_000));
        seed(differentPair, owner, "ETH_USDT", "NEW", TIME.plusSeconds(1));
        seed(filled, owner, "BTC_USDT", "FILLED", TIME.plusSeconds(2));
        seed(otherOrder, otherUser, "BTC_USDT", "NEW", TIME.minusNanos(1_000));

        ResultActions firstPage =
                mockMvc.perform(filteredOrders(owner).param("limit", "1"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data[*].id", contains(first.toString())))
                        .andExpect(jsonPath("$.pagination.hasMore").value(true));
        String cursor =
                mapper.readTree(firstPage.andReturn().getResponse().getContentAsString())
                        .path("pagination")
                        .path("nextCursor")
                        .asText();

        jdbc.update("UPDATE orders SET status = 'CANCELLED' WHERE id = ?", first);

        mockMvc.perform(filteredOrders(owner).param("cursor", cursor).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data[*].id", contains(sameTime.toString(), older.toString())))
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()));

        mockMvc.perform(filteredOrders(otherUser).param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", contains(otherOrder.toString())))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));

        mockMvc.perform(orders(owner))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath(
                                "$.data[*].id",
                                contains(
                                        filled.toString(),
                                        differentPair.toString(),
                                        first.toString(),
                                        sameTime.toString(),
                                        older.toString())));
    }

    @Test
    void serializesRecordedAmountsAsPlainStringsAndAbsentValuesAsNull() throws Exception {
        UUID unfilled = UUID.randomUUID();
        UUID filled = UUID.randomUUID();
        seed(unfilled, owner, "BTC_USDT", "PENDING_NEW", TIME.plusSeconds(1));
        seed(filled, owner, "BTC_USDT", "FILLED", TIME);
        jdbc.update(
                """
                UPDATE orders SET filled_quantity = quantity, filled_quote_quantity = 0.00000004,
                    avg_price = price, total_fee = 0.00000001, fee_asset = 'BTC' WHERE id = ?
                """,
                filled);

        mockMvc.perform(orders(owner).param("symbol", "BTC_USDT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(unfilled.toString()))
                .andExpect(jsonPath("$.data[0].quantity").value("0.00000002"))
                .andExpect(jsonPath("$.data[0].filledQuantity").value("0.00000000"))
                .andExpect(jsonPath("$.data[0].avgPrice").value(nullValue()))
                .andExpect(jsonPath("$.data[0].totalFee").value("0.00000000"))
                .andExpect(jsonPath("$.data[0].feeAsset").value(nullValue()))
                .andExpect(jsonPath("$.data[0].clientOrderId").value(nullValue()))
                .andExpect(jsonPath("$.data[0].stopPrice").value(nullValue()))
                .andExpect(jsonPath("$.data[1].id").value(filled.toString()))
                .andExpect(jsonPath("$.data[1].price").value("2.00000000"))
                .andExpect(jsonPath("$.data[1].avgPrice").value("2.00000000"))
                .andExpect(jsonPath("$.data[1].filledQuoteQuantity").value("0.00000004"))
                .andExpect(jsonPath("$.data[1].totalFee").value("0.00000001"))
                .andExpect(jsonPath("$.data[1].feeAsset").value("BTC"));

        mockMvc.perform(orders(owner).param("symbol", "XYZ_USDT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    private void seed(
            UUID id, UUID userId, String symbol, String status, OffsetDateTime createdAt) {
        jdbc.update(
                """
                INSERT INTO orders (id, user_id, symbol, side, type, time_in_force, price, quantity,
                    status, created_at)
                VALUES (?, ?, ?, 'BUY', 'LIMIT', 'GTC', 2, 0.00000002, ?, ?)
                """,
                id,
                userId,
                symbol,
                status,
                createdAt);
    }

    private static MockHttpServletRequestBuilder orders(UUID userId) {
        return get("/orders").header(HeaderConstants.X_USER_ID, userId.toString());
    }

    private static MockHttpServletRequestBuilder filteredOrders(UUID userId) {
        return orders(userId)
                .param("symbol", "btc-usdt")
                .param("status", "new", "partially_filled", " NEW ");
    }
}
