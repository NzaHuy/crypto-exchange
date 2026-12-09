package com.cryptoexchange.common.enums;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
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
        assertThat(OrderStatus.UNTRIGGERED.isTerminal()).isFalse();
        assertThat(OrderStatus.TRIGGERED.isTerminal()).isFalse();
    }

    @Test
    @DisplayName("OrderStatus.isActive correctly identifies resting order states")
    void shouldIdentifyActiveOrderStates() {
        assertThat(OrderStatus.NEW.isActive()).isTrue();
        assertThat(OrderStatus.PARTIALLY_FILLED.isActive()).isTrue();
        assertThat(OrderStatus.UNTRIGGERED.isActive()).isTrue();
        assertThat(OrderStatus.TRIGGERED.isActive()).isTrue();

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

    @Test
    @DisplayName("CandleInterval correctly parses from code and formats to JSON code")
    void shouldVerifyCandleIntervalCodes() {
        assertThat(CandleInterval.ONE_MINUTE.getCode()).isEqualTo("1m");
        assertThat(CandleInterval.FIVE_MINUTES.getCode()).isEqualTo("5m");
        assertThat(CandleInterval.FIFTEEN_MINUTES.getCode()).isEqualTo("15m");
        assertThat(CandleInterval.ONE_HOUR.getCode()).isEqualTo("1h");
        assertThat(CandleInterval.FOUR_HOURS.getCode()).isEqualTo("4h");
        assertThat(CandleInterval.ONE_DAY.getCode()).isEqualTo("1d");

        assertThat(CandleInterval.ONE_MINUTE.getDuration()).isEqualTo(Duration.ofMinutes(1));
        assertThat(CandleInterval.FIVE_MINUTES.getDuration()).isEqualTo(Duration.ofMinutes(5));
        assertThat(CandleInterval.FIFTEEN_MINUTES.getDuration()).isEqualTo(Duration.ofMinutes(15));
        assertThat(CandleInterval.ONE_HOUR.getDuration()).isEqualTo(Duration.ofHours(1));
        assertThat(CandleInterval.FOUR_HOURS.getDuration()).isEqualTo(Duration.ofHours(4));
        assertThat(CandleInterval.ONE_DAY.getDuration()).isEqualTo(Duration.ofDays(1));

        assertThat(CandleInterval.fromCode("1m")).isEqualTo(CandleInterval.ONE_MINUTE);
        assertThat(CandleInterval.fromCode("1h")).isEqualTo(CandleInterval.ONE_HOUR);

        assertThatThrownBy(() -> CandleInterval.fromCode("invalid"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CandleInterval.fromCode(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Interval code must not be null");
    }

    @Test
    @DisplayName("CancellationReason contains standard cancellation categories")
    void shouldVerifyCancellationReasons() {
        assertThat(CancellationReason.USER_REQUESTED.name()).isEqualTo("USER_REQUESTED");
        assertThat(CancellationReason.CIRCUIT_BREAKER.name()).isEqualTo("CIRCUIT_BREAKER");
        assertThat(CancellationReason.ADMIN_ACTION.name()).isEqualTo("ADMIN_ACTION");
        assertThat(CancellationReason.MARKET_HALTED.name()).isEqualTo("MARKET_HALTED");
    }
}
