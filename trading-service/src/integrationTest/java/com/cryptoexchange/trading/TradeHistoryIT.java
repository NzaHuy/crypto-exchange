package com.cryptoexchange.trading;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@AutoConfigureMockMvc
@Transactional
@TestPropertySource(
        properties = {
            "trading.kafka.consumer.auto-startup=false",
            "trading.snapshot.enabled=false"
        })
class TradeHistoryIT extends AbstractTradingIT {

    private static final OffsetDateTime EXECUTED_AT =
            OffsetDateTime.parse("2026-12-01T10:30:00.123456Z");

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void returnsOnlyTheCallersPerspectiveWithPlainDecimalStrings() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        UUID tradeId = UUID.randomUUID();
        UUID buyerOrderId = UUID.randomUUID();
        UUID sellerOrderId = UUID.randomUUID();
        insertTrade(tradeId, "BTC_USDT", buyer, seller, buyerOrderId, sellerOrderId, EXECUTED_AT);
        insertTrade(
                UUID.randomUUID(),
                "BTC_USDT",
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                EXECUTED_AT);

        mvc.perform(get("/trades").header(HeaderConstants.X_USER_ID, buyer.toString()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].tradeId").value(tradeId.toString()))
                .andExpect(jsonPath("$.data[0].orderId").value(buyerOrderId.toString()))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].side").value("BUY"))
                .andExpect(jsonPath("$.data[0].isMaker").value(false))
                .andExpect(jsonPath("$.data[0].price").isString())
                .andExpect(jsonPath("$.data[0].price").value("12.34000000"))
                .andExpect(jsonPath("$.data[0].quantity").isString())
                .andExpect(jsonPath("$.data[0].quantity").value("1.00000000"))
                .andExpect(jsonPath("$.data[0].quoteQuantity").isString())
                .andExpect(jsonPath("$.data[0].quoteQuantity").value("12.34000000"))
                .andExpect(jsonPath("$.data[0].fee").isString())
                .andExpect(jsonPath("$.data[0].fee").value("0.00000001"))
                .andExpect(jsonPath("$.data[0].feeAsset").value("BTC"))
                .andExpect(jsonPath("$.data[0].executedAt").value("2026-12-01T10:30:00.123456Z"))
                .andExpect(jsonPath("$.data[0].sellerOrderId").doesNotExist());

        mvc.perform(get("/trades").header(HeaderConstants.X_USER_ID, seller.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].tradeId").value(tradeId.toString()))
                .andExpect(jsonPath("$.data[0].orderId").value(sellerOrderId.toString()))
                .andExpect(jsonPath("$.data[0].side").value("SELL"))
                .andExpect(jsonPath("$.data[0].isMaker").value(true))
                .andExpect(jsonPath("$.data[0].fee").value("0.01000000"))
                .andExpect(jsonPath("$.data[0].feeAsset").value("USDT"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "old-usdt")
    void paginatesAcrossBothSidesWithoutSkippingTiedTrades(String symbol) throws Exception {
        UUID user = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID first = UUID.fromString("80000000-0000-0000-0000-000000000004");
        UUID second = UUID.fromString("7fffffff-0000-0000-0000-000000000003");
        UUID third = UUID.randomUUID();
        insertTrade(first, "OLD_USDT", user, other, EXECUTED_AT);
        insertTrade(second, "OLD_USDT", other, user, EXECUTED_AT);
        insertTrade(third, "OLD_USDT", user, other, EXECUTED_AT.minusNanos(1_000));
        insertTrade(UUID.randomUUID(), "ETH_USDT", user, other, EXECUTED_AT.plusSeconds(1));
        insertTrade(UUID.randomUUID(), "OLD_USDT", other, UUID.randomUUID(), EXECUTED_AT);

        String path = symbol == null ? "/trades" : "/trades?symbol=" + symbol;
        int pageSize = symbol == null ? 2 : 1;

        String response =
                mvc.perform(
                                get(path)
                                        .param("limit", Integer.toString(pageSize))
                                        .header(HeaderConstants.X_USER_ID, user.toString()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.length()").value(pageSize))
                        .andExpect(
                                jsonPath("$.data[" + (pageSize - 1) + "].tradeId")
                                        .value(first.toString()))
                        .andExpect(jsonPath("$.pagination.hasMore").value(true))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String cursor = objectMapper.readTree(response).at("/pagination/nextCursor").asText();

        mvc.perform(
                        get(path)
                                .param("limit", "2")
                                .param("cursor", cursor)
                                .header(HeaderConstants.X_USER_ID, user.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].tradeId").value(second.toString()))
                .andExpect(jsonPath("$.data[1].tradeId").value(third.toString()))
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @Test
    void usesDefaultPageSizeAndStopsWhenTheLimitExactlyMatchesTheHistory() throws Exception {
        UUID user = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        for (int index = 1; index <= 21; index++) {
            insertTrade(
                    UUID.randomUUID(), "BTC_USDT", user, other, EXECUTED_AT.minusSeconds(index));
        }

        mvc.perform(get("/trades").header(HeaderConstants.X_USER_ID, user.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(20))
                .andExpect(jsonPath("$.pagination.hasMore").value(true));

        mvc.perform(
                        get("/trades")
                                .param("limit", "21")
                                .header(HeaderConstants.X_USER_ID, user.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(21))
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));
    }

    @Test
    void returnsAnEmptyPageForAnUnknownSymbolAndRequiresAuthentication() throws Exception {
        UUID user = UUID.randomUUID();
        insertTrade(UUID.randomUUID(), "BTC_USDT", user, UUID.randomUUID(), EXECUTED_AT);

        mvc.perform(
                        get("/trades")
                                .param("symbol", "FAKE_USDT")
                                .header(HeaderConstants.X_USER_ID, user.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()))
                .andExpect(jsonPath("$.pagination.hasMore").value(false));

        mvc.perform(get("/trades")).andExpect(status().isUnauthorized());
    }

    @Test
    void reportsAnInconsistentTradeEvenWhenBothSidesMatchTheCaller() throws Exception {
        UUID user = UUID.randomUUID();
        insertTrade(UUID.randomUUID(), "BTC_USDT", user, user, EXECUTED_AT);

        mvc.perform(get("/trades").header(HeaderConstants.X_USER_ID, user.toString()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));
    }

    private void insertTrade(
            UUID id, String symbol, UUID buyer, UUID seller, OffsetDateTime executedAt) {
        insertTrade(id, symbol, buyer, seller, UUID.randomUUID(), UUID.randomUUID(), executedAt);
    }

    private void insertTrade(
            UUID id,
            String symbol,
            UUID buyer,
            UUID seller,
            UUID buyerOrder,
            UUID sellerOrder,
            OffsetDateTime executedAt) {
        jdbc.update(
                """
                INSERT INTO trades (id, trade_sequence, symbol, buyer_order_id, seller_order_id,
                    buyer_user_id, seller_user_id, price, quantity, quote_quantity,
                    buyer_fee, buyer_fee_asset, seller_fee, seller_fee_asset, maker_side, executed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 12.34, 1, 12.34, 0.00000001, 'BTC', 0.01, 'USDT', 'SELL', ?)
                """,
                id,
                id.getLeastSignificantBits(),
                symbol,
                buyerOrder,
                sellerOrder,
                buyer,
                seller,
                executedAt);
    }
}
