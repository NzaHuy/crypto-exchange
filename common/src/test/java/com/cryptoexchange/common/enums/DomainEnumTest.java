package com.cryptoexchange.common.enums;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DomainEnumTest {

    @Test
    @DisplayName("OrderStatus.isTerminal correctly identifies terminal states")
    void shouldIdentifyTerminalOrderStates() {
        assertThat(OrderStatus.FILLED.isTerminal()).isTrue();
        assertThat(OrderStatus.CANCELLED.isTerminal()).isTrue();
        assertThat(OrderStatus.EXPIRED.isTerminal()).isTrue();
        assertThat(OrderStatus.REJECTED.isTerminal()).isTrue();

        assertThat(OrderStatus.PENDING_NEW.isTerminal()).isFalse();
        assertThat(OrderStatus.NEW.isTerminal()).isFalse();
        assertThat(OrderStatus.PARTIALLY_FILLED.isTerminal()).isFalse();
    }

    @Test
    @DisplayName("OrderStatus.isActive correctly identifies resting order states")
    void shouldIdentifyActiveOrderStates() {
        assertThat(OrderStatus.NEW.isActive()).isTrue();
        assertThat(OrderStatus.PARTIALLY_FILLED.isActive()).isTrue();

        assertThat(OrderStatus.PENDING_NEW.isActive()).isFalse();
        assertThat(OrderStatus.FILLED.isActive()).isFalse();
        assertThat(OrderStatus.CANCELLED.isActive()).isFalse();
        assertThat(OrderStatus.EXPIRED.isActive()).isFalse();
        assertThat(OrderStatus.REJECTED.isActive()).isFalse();
    }

    @Test
    @DisplayName("ErrorCode defines correct HTTP status mappings")
    void shouldVerifyErrorCodeHttpStatus() {
        assertThat(ErrorCode.INTERNAL_SERVER_ERROR.getHttpStatus()).isEqualTo(500);
        assertThat(ErrorCode.INVALID_INPUT.getHttpStatus()).isEqualTo(400);
        assertThat(ErrorCode.RESOURCE_NOT_FOUND.getHttpStatus()).isEqualTo(404);
        assertThat(ErrorCode.UNAUTHORIZED.getHttpStatus()).isEqualTo(401);
        assertThat(ErrorCode.FORBIDDEN.getHttpStatus()).isEqualTo(403);
        assertThat(ErrorCode.INSUFFICIENT_BALANCE.getHttpStatus()).isEqualTo(400);
        assertThat(ErrorCode.USER_ALREADY_EXISTS.getHttpStatus()).isEqualTo(409);
        assertThat(ErrorCode.RATE_LIMIT_EXCEEDED.getHttpStatus()).isEqualTo(429);
    }
}
