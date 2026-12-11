package com.cryptoexchange.trading.controller;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.dto.OrderResponse;
import com.cryptoexchange.trading.dto.PlaceOrderRequest;
import com.cryptoexchange.trading.security.TraceIdResolver;
import com.cryptoexchange.trading.service.OrderPlacementService;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** REST controller exposing authenticated spot order placement endpoints. */
@RestController
public class OrderController {

    private final OrderPlacementService orderPlacementService;
    private final ObjectProvider<Tracer> tracerProvider;

    public OrderController(
            OrderPlacementService orderPlacementService, ObjectProvider<Tracer> tracerProvider) {
        this.orderPlacementService = orderPlacementService;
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
}
