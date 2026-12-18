package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.exception.ForbiddenException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.common.response.PaginationMeta;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.dto.OrderListQuery;
import com.cryptoexchange.trading.dto.OrderReadResponse;
import com.cryptoexchange.trading.repository.OrderQueryRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Serves the current committed view of a user's orders. */
@Service
public class OrderQueryService {

    private final OrderQueryRepository orderQueryRepository;

    public OrderQueryService(OrderQueryRepository orderQueryRepository) {
        this.orderQueryRepository = orderQueryRepository;
    }

    @Transactional(readOnly = true)
    public ApiResponse<List<OrderReadResponse>> listOrders(UUID userId, OrderListQuery query) {
        List<OrderEntity> rows = orderQueryRepository.findPage(userId, query);
        boolean hasMore = rows.size() > query.limit();
        List<OrderEntity> page = hasMore ? rows.subList(0, query.limit()) : rows;
        String nextCursor = null;
        if (hasMore) {
            OrderEntity lastOrder = page.getLast();
            nextCursor = CursorUtils.encode(lastOrder.getCreatedAt(), lastOrder.getId());
        }

        return ApiResponse.ok(
                page.stream().map(OrderReadResponse::from).toList(),
                new PaginationMeta(nextCursor, hasMore));
    }

    @Transactional(readOnly = true)
    public ApiResponse<OrderReadResponse> getOrder(UUID userId, UUID orderId) {
        OrderEntity order =
                orderQueryRepository
                        .findById(orderId)
                        .orElseThrow(() -> new ResourceNotFoundException("Order", orderId));
        if (!order.getUserId().equals(userId)) {
            throw new ForbiddenException("Order does not belong to the authenticated user");
        }
        return ApiResponse.ok(OrderReadResponse.from(order));
    }
}
