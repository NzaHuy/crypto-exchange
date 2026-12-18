package com.cryptoexchange.trading.controller;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.dto.OrderReadResponse;
import com.cryptoexchange.trading.service.OrderQueryService;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Retrieves a single order owned by the authenticated user. */
@RestController
public class SingleOrderController {

    private final OrderQueryService orderQueryService;

    public SingleOrderController(OrderQueryService orderQueryService) {
        this.orderQueryService = orderQueryService;
    }

    @GetMapping("/orders/{orderId}")
    public ApiResponse<OrderReadResponse> getOrder(
            @AuthenticationPrincipal UUID userId, @PathVariable UUID orderId) {
        return orderQueryService.getOrder(userId, orderId);
    }
}
