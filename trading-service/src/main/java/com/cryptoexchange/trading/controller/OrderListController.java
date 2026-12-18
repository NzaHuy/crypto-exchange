package com.cryptoexchange.trading.controller;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.dto.OrderListQuery;
import com.cryptoexchange.trading.dto.OrderReadResponse;
import com.cryptoexchange.trading.service.OrderQueryService;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Lists orders owned by the authenticated user. */
@RestController
public class OrderListController {

    private final OrderQueryService orderQueryService;

    public OrderListController(OrderQueryService orderQueryService) {
        this.orderQueryService = orderQueryService;
    }

    @GetMapping("/orders")
    public ApiResponse<List<OrderReadResponse>> listOrders(
            @AuthenticationPrincipal UUID userId,
            @RequestParam MultiValueMap<String, String> parameters) {
        return orderQueryService.listOrders(userId, OrderListQuery.from(parameters));
    }
}
