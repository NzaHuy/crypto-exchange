package com.cryptoexchange.trading.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.trading.config.SecurityConfig;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.dto.OrderListQuery;
import com.cryptoexchange.trading.repository.OrderQueryRepository;
import com.cryptoexchange.trading.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.trading.security.Http403AccessDeniedHandler;
import com.cryptoexchange.trading.service.OrderQueryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(OrderListController.class)
@Import({
    SecurityConfig.class,
    Http401AuthenticationEntryPoint.class,
    Http403AccessDeniedHandler.class,
    OrderQueryService.class
})
class OrderListControllerTest {

    private static final UUID USER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final UUID ORDER_ID = UUID.fromString("01930000-0000-7000-8000-000000000021");
    private static final Instant CURSOR_TIME = Instant.parse("2026-01-01T00:00:00.123456Z");

    @Autowired private MockMvc mockMvc;
    @MockBean private OrderQueryRepository repository;

    @Test
    void acceptsNormalizedFiltersAndACompositeCursor() throws Exception {
        mockMvc.perform(
                        orders().param("symbol", " btc-usdt ")
                                .param("status", "new", " filled ", "NEW")
                                .param("limit", "100")
                                .param("cursor", CursorUtils.encode(CURSOR_TIME, ORDER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()));
    }

    @Test
    void nextCursorPointsToLastReturnedOrderAndOmitsTheLookaheadOrder() throws Exception {
        UUID lookaheadId = UUID.fromString("01930000-0000-7000-8000-000000000020");
        when(repository.findPage(USER_ID, new OrderListQuery(null, Set.of(), null, 1)))
                .thenReturn(List.of(order(ORDER_ID), order(lookaheadId)));

        mockMvc.perform(orders().param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", contains(ORDER_ID.toString())))
                .andExpect(jsonPath("$.data[0].price").value(nullValue()))
                .andExpect(jsonPath("$.pagination.hasMore").value(true))
                .andExpect(
                        jsonPath("$.pagination.nextCursor")
                                .value(CursorUtils.encode(CURSOR_TIME, ORDER_ID)));
    }

    @Test
    void finalPageWithRowsHasNoMoreAndNullNextCursor() throws Exception {
        when(repository.findPage(USER_ID, new OrderListQuery(null, Set.of(), null, 1)))
                .thenReturn(List.of(order(ORDER_ID)));

        mockMvc.perform(orders().param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", contains(ORDER_ID.toString())))
                .andExpect(jsonPath("$.pagination.hasMore").value(false))
                .andExpect(jsonPath("$.pagination.nextCursor").value(nullValue()));
    }

    private static OrderEntity order(UUID id) {
        return new OrderEntity(
                id,
                null,
                USER_ID,
                "BTC_USDT",
                OrderSide.BUY,
                OrderType.MARKET,
                TimeInForce.IOC,
                null,
                BigDecimal.ONE,
                null,
                OrderStatus.PENDING_NEW,
                CURSOR_TIME,
                CURSOR_TIME);
    }

    @ParameterizedTest
    @MethodSource("invalidFilters")
    void rejectsInvalidQueryBeforeReadingOrders(String field, String[] values) throws Exception {
        mockMvc.perform(orders().param(field, values))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Invalid parameter value for: " + field));
        verifyNoInteractions(repository);
    }

    private static Stream<Arguments> invalidFilters() {
        return Stream.of(
                Arguments.of("symbol", new String[] {""}),
                Arguments.of("symbol", new String[] {"BTC"}),
                Arguments.of("symbol", new String[] {"BTC_USDT", "ETH_USDT"}),
                Arguments.of("status", new String[] {""}),
                Arguments.of("status", new String[] {"NEW", ""}),
                Arguments.of("status", new String[] {"NEW,FILLED"}),
                Arguments.of("status", new String[] {"NEW", "UNKNOWN"}),
                Arguments.of("limit", new String[] {""}),
                Arguments.of("limit", new String[] {"0"}),
                Arguments.of("limit", new String[] {"101"}),
                Arguments.of("limit", new String[] {"abc"}),
                Arguments.of("limit", new String[] {"20", "100"}),
                Arguments.of("cursor", new String[] {""}),
                Arguments.of("cursor", new String[] {"bad!!!"}),
                Arguments.of("cursor", new String[] {CursorUtils.encode(CURSOR_TIME)}),
                Arguments.of("cursor", new String[] {"B".repeat(129)}),
                Arguments.of("cursor", new String[] {"first", "second"}),
                Arguments.of(
                        "cursor",
                        new String[] {CursorUtils.encode(CURSOR_TIME.plusNanos(1), ORDER_ID)}),
                Arguments.of("cursor", new String[] {CursorUtils.encode(Instant.MAX, ORDER_ID)}),
                Arguments.of("cursor", new String[] {CursorUtils.encode(Instant.MIN, ORDER_ID)}));
    }

    private static MockHttpServletRequestBuilder orders() {
        return get("/orders").header(HeaderConstants.X_USER_ID, USER_ID.toString());
    }
}
