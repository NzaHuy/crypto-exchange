package com.cryptoexchange.trading.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.ForbiddenException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.trading.config.SecurityConfig;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.security.Http401AuthenticationEntryPoint;
import com.cryptoexchange.trading.security.Http403AccessDeniedHandler;
import com.cryptoexchange.trading.service.OrderCancellationService;
import com.cryptoexchange.trading.service.OrderPlacementService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderController.class)
@Import({
    SecurityConfig.class,
    Http401AuthenticationEntryPoint.class,
    Http403AccessDeniedHandler.class
})
class OrderControllerTest {

    private static final UUID USER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final UUID ORDER_ID = UUID.fromString("01930000-0000-7000-8000-000000000202");

    @Autowired private MockMvc mockMvc;

    @MockBean private OrderPlacementService orderPlacementService;
    @MockBean private OrderCancellationService orderCancellationService;

    @Test
    @DisplayName(
            "POST /orders returns 201 Created with PENDING_NEW order and string-formatted decimals")
    void shouldReturn201OnValidOrder() throws Exception {
        OrderResponse response = sampleOrderResponse();
        when(orderPlacementService.placeOrder(
                        eq(USER_ID), any(PlaceOrderRequest.class), anyString()))
                .thenReturn(response);

        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00",
                  "timeInForce": "GTC",
                  "clientOrderId": "my-order-1"
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .header(HeaderConstants.X_USER_ROLE, "ROLE_USER")
                                .header(HeaderConstants.X_TRACE_ID, "trace-abc")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$.data.clientOrderId").value("my-order-1"))
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.side").value("BUY"))
                .andExpect(jsonPath("$.data.type").value("LIMIT"))
                .andExpect(jsonPath("$.data.timeInForce").value("GTC"))
                .andExpect(jsonPath("$.data.price").value("50000.00"))
                .andExpect(jsonPath("$.data.quantity").value("0.10000"))
                .andExpect(jsonPath("$.data.status").value("PENDING_NEW"));

        verify(orderPlacementService)
                .placeOrder(eq(USER_ID), any(PlaceOrderRequest.class), eq("trace-abc"));
    }

    @Test
    @DisplayName("POST /api/v1/trading/orders canonical path also returns 201 Created")
    void shouldSupportCanonicalPath() throws Exception {
        when(orderPlacementService.placeOrder(
                        eq(USER_ID), any(PlaceOrderRequest.class), anyString()))
                .thenReturn(sampleOrderResponse());

        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/trading/orders")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING_NEW"));
    }

    @Test
    @DisplayName("POST /orders without X-User-Id returns 401 UNAUTHORIZED RFC 7807")
    void shouldReturn401WhenUnauthenticated() throws Exception {
        mockMvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("POST /orders with malformed X-User-Id returns 401 TOKEN_INVALID")
    void shouldReturn401WhenUserIdMalformed() throws Exception {
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, "not-a-uuid")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    @DisplayName("POST /orders rejects blank or invalid clientOrderId with 400 INVALID_INPUT")
    void shouldRejectInvalidClientOrderId() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00",
                  "clientOrderId": "   "
                }
                """;

        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.errors[0].field").value("clientOrderId"));
    }

    @Test
    @DisplayName("POST /orders maps InsufficientBalance, DuplicateResource, and ServiceUnavailable")
    void shouldMapDomainExceptionsToHttpStatuses() throws Exception {
        String body =
                """
                {
                  "symbol": "BTC_USDT",
                  "side": "BUY",
                  "type": "LIMIT",
                  "quantity": "0.10000",
                  "price": "50000.00"
                }
                """;

        when(orderPlacementService.placeOrder(eq(USER_ID), any(), anyString()))
                .thenThrow(new InsufficientBalanceException("Insufficient USDT"));
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_BALANCE"));

        when(orderPlacementService.placeOrder(eq(USER_ID), any(), anyString()))
                .thenThrow(
                        new DuplicateResourceException(
                                ErrorCode.DUPLICATE_RESOURCE, "Duplicate clientOrderId"));
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));

        when(orderPlacementService.placeOrder(eq(USER_ID), any(), anyString()))
                .thenThrow(
                        new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "Wallet unavailable"));
        mockMvc.perform(
                        post("/orders")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("DELETE /api/v1/trading/orders/{orderId} returns 202 Accepted")
    void shouldReturn202OnCancelOrderCanonicalPath() throws Exception {
        when(orderCancellationService.cancelOrder(eq(USER_ID), eq(ORDER_ID), anyString()))
                .thenReturn(sampleOrderResponse(OrderStatus.NEW));

        mockMvc.perform(
                        delete("/api/v1/trading/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString())
                                .header(HeaderConstants.X_TRACE_ID, "trace-del-1"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.id").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$.data.status").value("NEW"));

        verify(orderCancellationService).cancelOrder(USER_ID, ORDER_ID, "trace-del-1");
    }

    @Test
    @DisplayName("DELETE /orders/{orderId} gateway-rewritten path also returns 202 Accepted")
    void shouldReturn202OnCancelOrderGatewayPath() throws Exception {
        when(orderCancellationService.cancelOrder(eq(USER_ID), eq(ORDER_ID), anyString()))
                .thenReturn(sampleOrderResponse(OrderStatus.PARTIALLY_FILLED));

        mockMvc.perform(
                        delete("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.id").value(ORDER_ID.toString()))
                .andExpect(jsonPath("$.data.status").value("PARTIALLY_FILLED"));
    }

    @Test
    @DisplayName("DELETE /api/v1/trading/orders/{orderId} without X-User-Id returns 401")
    void shouldReturn401OnUnauthenticatedCancel() throws Exception {
        mockMvc.perform(delete("/api/v1/trading/orders/{orderId}", ORDER_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("DELETE /orders/{orderId} with invalid UUID returns 400 INVALID_INPUT")
    void shouldReturn400OnInvalidOrderIdFormat() throws Exception {
        mockMvc.perform(
                        delete("/orders/{orderId}", "not-a-uuid")
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("DELETE /orders/{orderId} maps 404, 403, and 400 cancel errors to RFC 7807")
    void shouldMapCancelDomainExceptions() throws Exception {
        when(orderCancellationService.cancelOrder(eq(USER_ID), eq(ORDER_ID), anyString()))
                .thenThrow(
                        new ResourceNotFoundException(
                                ErrorCode.ORDER_NOT_FOUND, "Order not found"));
        mockMvc.perform(
                        delete("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));

        when(orderCancellationService.cancelOrder(eq(USER_ID), eq(ORDER_ID), anyString()))
                .thenThrow(new ForbiddenException("Order does not belong to user"));
        mockMvc.perform(
                        delete("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        when(orderCancellationService.cancelOrder(eq(USER_ID), eq(ORDER_ID), anyString()))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.ORDER_ALREADY_TERMINATED, "Already cancelled"));
        mockMvc.perform(
                        delete("/orders/{orderId}", ORDER_ID)
                                .header(HeaderConstants.X_USER_ID, USER_ID.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ORDER_ALREADY_TERMINATED"));
    }

    private static OrderResponse sampleOrderResponse() {
        return sampleOrderResponse(OrderStatus.PENDING_NEW);
    }

    private static OrderResponse sampleOrderResponse(OrderStatus status) {
        return new OrderResponse(
                ORDER_ID,
                "my-order-1",
                "BTC_USDT",
                OrderSide.BUY,
                OrderType.LIMIT,
                TimeInForce.GTC,
                new BigDecimal("50000.00"),
                null,
                new BigDecimal("0.10000"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                status,
                Instant.parse("2026-12-10T00:00:00Z"));
    }
}
