package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.enums.OrderType;
import com.cryptoexchange.common.enums.TimeInForce;
import com.cryptoexchange.common.exception.ForbiddenException;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.domain.OrderEntity;
import com.cryptoexchange.trading.dto.OrderReadResponse;
import com.cryptoexchange.trading.repository.OrderQueryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderQueryServiceTest {

    private static final UUID OWNER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final UUID OTHER_USER_ID =
            UUID.fromString("01930000-0000-7000-8000-000000000102");
    private static final UUID ORDER_ID = UUID.fromString("01930000-0000-7000-8000-000000000021");
    private static final Instant CREATED_AT = Instant.parse("2026-01-01T00:00:00.123456Z");

    @Mock private OrderQueryRepository orderQueryRepository;

    private OrderQueryService orderQueryService;

    @BeforeEach
    void setUp() {
        orderQueryService = new OrderQueryService(orderQueryRepository);
    }

    @Test
    void getOrderReturnsOrderDetailsForOwner() {
        OrderEntity order = sampleOrder();
        when(orderQueryRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        ApiResponse<OrderReadResponse> response = orderQueryService.getOrder(OWNER_ID, ORDER_ID);

        assertThat(response.pagination()).isNull();
        assertThat(response.data()).isNotNull();
        assertThat(response.data().id()).isEqualTo(ORDER_ID);
        assertThat(response.data().symbol()).isEqualTo("BTC_USDT");
        assertThat(response.data().price()).isEqualTo("50000.00000000");
        assertThat(response.data().quantity()).isEqualTo("0.00000002");
    }

    @Test
    void getOrderThrowsResourceNotFoundWhenMissing() {
        when(orderQueryRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderQueryService.getOrder(OWNER_ID, ORDER_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getOrderThrowsForbiddenWhenOwnedByAnotherUser() {
        when(orderQueryRepository.findById(ORDER_ID)).thenReturn(Optional.of(sampleOrder()));

        assertThatThrownBy(() -> orderQueryService.getOrder(OTHER_USER_ID, ORDER_ID))
                .isInstanceOf(ForbiddenException.class);
    }

    private static OrderEntity sampleOrder() {
        return new OrderEntity(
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
    }
}
