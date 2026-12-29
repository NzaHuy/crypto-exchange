package com.cryptoexchange.trading.controller;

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
import com.cryptoexchange.trading.config.SecurityConfig;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.repository.OrderQueryRepository;
import com.cryptoexchange.trading.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.trading.security.Http403AccessDeniedHandler;
import com.cryptoexchange.trading.service.OrderQueryService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(SingleOrderController.class)
@Import({
    SecurityConfig.class,
    Http401AuthenticationEntryPoint.class,
    Http403AccessDeniedHandler.class,
    OrderQueryService.class
})
class SingleOrderControllerTest {

    private static final UUID OWNER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final UUID OTHER_USER_ID =
            UUID.fromString("01930000-0000-7000-8000-000000000102");
    private static final UUID ORDER_ID = UUID.fromString("01930000-0000-7000-8000-000000000021");
    private static final Instant CREATED_AT = Instant.parse("2026-01-01T00:00:00.123456Z");

    @Autowired private MockMvc mockMvc;
    @MockBean private OrderQueryRepository repository;

    @Test
    void returnsOrderWhenOwnedByAuthenticatedUser() throws Exception {
        OrderEntity order =
                new OrderEntity(
                        ORDER_ID,
                        "cli-123",
                        OWNER_ID,
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.LIMIT,
                        TimeInForce.GTC,
                        new BigDecimal("50000.00000000"),
                        new BigDecimal("0.00000002"),
                        null,
                        OrderStatus.NEW,
                        CREATED_AT,
                        CREATED_AT);
        when(repository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        mockMvc.perform(
                        get("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, OWNER_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$.data.clientOrderId").value("cli-123"))
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.side").value("BUY"))
                .andExpect(jsonPath("$.data.type").value("LIMIT"))
                .andExpect(jsonPath("$.data.timeInForce").value("GTC"))
                .andExpect(jsonPath("$.data.price").value("50000.00000000"))
                .andExpect(jsonPath("$.data.stopPrice").value(nullValue()))
                .andExpect(jsonPath("$.data.quantity").value("0.00000002"))
                .andExpect(jsonPath("$.data.filledQuantity").value("0"))
                .andExpect(jsonPath("$.data.filledQuoteQuantity").value("0"))
                .andExpect(jsonPath("$.data.avgPrice").value(nullValue()))
                .andExpect(jsonPath("$.data.totalFee").value("0"))
                .andExpect(jsonPath("$.data.feeAsset").value(nullValue()))
                .andExpect(jsonPath("$.data.status").value("NEW"))
                .andExpect(jsonPath("$.data.createdAt").value(CREATED_AT.toString()));
    }

    @Test
    void returnsNotFoundWhenOrderDoesNotExist() throws Exception {
        when(repository.findById(ORDER_ID)).thenReturn(Optional.empty());

        mockMvc.perform(
                        get("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, OWNER_ID.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void returnsForbiddenWhenOrderBelongsToAnotherUser() throws Exception {
        OrderEntity order =
                new OrderEntity(
                        ORDER_ID,
                        null,
                        OWNER_ID,
                        "BTC_USDT",
                        OrderSide.BUY,
                        OrderType.MARKET,
                        TimeInForce.IOC,
                        null,
                        BigDecimal.ONE,
                        null,
                        OrderStatus.FILLED,
                        CREATED_AT,
                        CREATED_AT);
        when(repository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        mockMvc.perform(
                        get("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, OTHER_USER_ID.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void returnsBadRequestWhenOrderIdIsMalformedUuid() throws Exception {
        mockMvc.perform(
                        get("/orders/{orderId}", "not-a-uuid")
                                .header(HeaderConstants.X_USER_ID, OWNER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("Invalid parameter value for: orderId"));
        verifyNoInteractions(repository);
    }

    @Test
    void returnsUnauthorizedWhenUserHeaderIsMissing() throws Exception {
        mockMvc.perform(get("/orders/{orderId}", ORDER_ID)).andExpect(status().isUnauthorized());
        verifyNoInteractions(repository);
    }
}
