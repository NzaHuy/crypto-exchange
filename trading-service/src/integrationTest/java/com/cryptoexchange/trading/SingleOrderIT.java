package com.cryptoexchange.trading;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
@TestPropertySource(properties = "trading.kafka.consumer.auto-startup=false")
class SingleOrderIT extends AbstractTradingIT {

    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-01-01T00:00:00.123457Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;

    private final UUID owner = UUID.randomUUID();
    private final UUID otherUser = UUID.randomUUID();

    @AfterEach
    void removeFixtures() {
        jdbc.update("DELETE FROM orders WHERE user_id IN (?, ?)", owner, otherUser);
    }

    @Test
    void returnsOwnOrderWithPlainStringAmountsAndNoStoreCacheHeader() throws Exception {
        UUID unfilledOrderId = UUID.randomUUID();
        UUID filledOrderId = UUID.randomUUID();
        seed(unfilledOrderId, owner, "BTC_USDT", "PENDING_NEW", TIME);
        seed(filledOrderId, owner, "BTC_USDT", "FILLED", TIME.plusSeconds(1));
        jdbc.update(
                """
                UPDATE orders SET filled_quantity = quantity, filled_quote_quantity = 0.00000004,
                    avg_price = price, total_fee = 0.00000001, fee_asset = 'BTC' WHERE id = ?
                """,
                filledOrderId);

        mockMvc.perform(orderRequest(owner, unfilledOrderId.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.data.id").value(unfilledOrderId.toString()))
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.price").value("2.00000000"))
                .andExpect(jsonPath("$.data.quantity").value("0.00000002"))
                .andExpect(jsonPath("$.data.filledQuantity").value("0.00000000"))
                .andExpect(jsonPath("$.data.filledQuoteQuantity").value("0.00000000"))
                .andExpect(jsonPath("$.data.avgPrice").value(nullValue()))
                .andExpect(jsonPath("$.data.totalFee").value("0.00000000"))
                .andExpect(jsonPath("$.data.feeAsset").value(nullValue()))
                .andExpect(jsonPath("$.data.status").value("PENDING_NEW"));

        mockMvc.perform(orderRequest(owner, filledOrderId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(filledOrderId.toString()))
                .andExpect(jsonPath("$.data.filledQuantity").value("0.00000002"))
                .andExpect(jsonPath("$.data.filledQuoteQuantity").value("0.00000004"))
                .andExpect(jsonPath("$.data.avgPrice").value("2.00000000"))
                .andExpect(jsonPath("$.data.totalFee").value("0.00000001"))
                .andExpect(jsonPath("$.data.feeAsset").value("BTC"))
                .andExpect(jsonPath("$.data.status").value("FILLED"));
    }

    @Test
    void returnsForbiddenWhenQueryingAnotherUsersOrder() throws Exception {
        UUID orderId = UUID.randomUUID();
        seed(orderId, owner, "BTC_USDT", "NEW", TIME);

        mockMvc.perform(orderRequest(otherUser, orderId.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void returnsNotFoundWhenOrderDoesNotExist() throws Exception {
        mockMvc.perform(orderRequest(owner, UUID.randomUUID().toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void returnsBadRequestWhenOrderIdIsMalformedUuid() throws Exception {
        mockMvc.perform(orderRequest(owner, "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/orders/{orderId}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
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

    private static MockHttpServletRequestBuilder orderRequest(UUID userId, String orderId) {
        return get("/orders/{orderId}", orderId)
                .header(HeaderConstants.X_USER_ID, userId.toString());
    }
}
