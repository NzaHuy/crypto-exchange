package com.cryptoexchange.trading.controller;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.security.TraceIdResolver;
import com.cryptoexchange.trading.service.OrderCancellationService;
import com.cryptoexchange.trading.service.OrderPlacementService;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** REST controller exposing authenticated spot order placement and cancellation endpoints. */
@RestController
public class OrderController {

    private final OrderPlacementService orderPlacementService;
    private final OrderCancellationService orderCancellationService;
    private final ObjectProvider<Tracer> tracerProvider;

    public OrderController(
            OrderPlacementService orderPlacementService,
            OrderCancellationService orderCancellationService,
            ObjectProvider<Tracer> tracerProvider) {
        this.orderPlacementService = orderPlacementService;
        this.orderCancellationService = orderCancellationService;
        this.tracerProvider = tracerProvider;
    }

    /**
     * Places a new spot order, synchronously reserving pre-trade funds in Wallet Service and
     * recording a transactional outbox command in the same database transaction.
     *
     * <p>Mapped to /api/v1/trading/orders (spec canonical) and /orders (rewritten by API Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @param request validated order placement payload
     * @param httpRequest incoming servlet request for trace ID resolution
     * @return 201 Created with order in PENDING_NEW status wrapped in ApiResponse envelope
     */
    @PostMapping({"/api/v1/trading/orders", "/orders"})
    public ResponseEntity<ApiResponse<OrderResponse>> placeOrder(
            @AuthenticationPrincipal UUID userId,
            @Valid @RequestBody PlaceOrderRequest request,
            HttpServletRequest httpRequest) {
        String traceId = TraceIdResolver.resolveTraceId(httpRequest, tracerProvider);
        OrderResponse response = orderPlacementService.placeOrder(userId, request, traceId);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(response));
    }

    /**
     * Requests cancellation of an active resting order owned by the authenticated user by writing a
     * transactional {@code CANCEL_ORDER} outbox command for the matching engine.
     *
     * <p>Mapped to /api/v1/trading/orders/{orderId} (spec canonical) and /orders/{orderId}
     * (rewritten by API Gateway).
     *
     * @param userId authenticated user identifier extracted from security context
     * @param orderId identifier of the order to cancel
     * @param httpRequest incoming servlet request for trace ID resolution
     * @return 202 Accepted with current order snapshot wrapped in ApiResponse envelope
     */
    @DeleteMapping({"/api/v1/trading/orders/{orderId}", "/orders/{orderId}"})
    public ResponseEntity<ApiResponse<OrderResponse>> cancelOrder(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID orderId,
            HttpServletRequest httpRequest) {
        String traceId = TraceIdResolver.resolveTraceId(httpRequest, tracerProvider);
        OrderResponse response = orderCancellationService.cancelOrder(userId, orderId, traceId);
        return ResponseEntity.accepted().body(ApiResponse.ok(response));
    }
}
