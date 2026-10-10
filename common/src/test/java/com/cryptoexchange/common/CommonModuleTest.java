package com.cryptoexchange.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CommonModuleTest {

    @Test
    @DisplayName("KafkaTopicConstants defines canonical topics and resolves DLT topic names")
    void shouldResolveKafkaTopicConstantsAndDlt() {
        assertThat(com.cryptoexchange.common.constant.KafkaTopicConstants.ORDER_COMMANDS)
                .isEqualTo("trading.order-commands");
        assertThat(com.cryptoexchange.common.constant.KafkaTopicConstants.ORDER_EVENTS)
                .isEqualTo("trading.order-events");
        assertThat(com.cryptoexchange.common.constant.KafkaTopicConstants.TRADES)
                .isEqualTo("trading.trades");
        assertThat(com.cryptoexchange.common.constant.KafkaTopicConstants.MARKET_DATA_TICKS)
                .isEqualTo("marketdata.ticks");
        assertThat(
                        com.cryptoexchange.common.constant.KafkaTopicConstants.dltTopic(
                                "trading.order-commands"))
                .isEqualTo("trading.order-commands.DLT");
    }

    @Test
    @DisplayName("HeaderConstants defines correct rate limiting and identity headers")
    void shouldDefineCorrectHeaderConstants() {
        assertThat(com.cryptoexchange.common.constant.HeaderConstants.X_USER_ID)
                .isEqualTo("X-User-Id");
        assertThat(com.cryptoexchange.common.constant.HeaderConstants.X_USER_ROLE)
                .isEqualTo("X-User-Role");
        assertThat(com.cryptoexchange.common.constant.HeaderConstants.X_TRACE_ID)
                .isEqualTo("X-Trace-Id");
        assertThat(com.cryptoexchange.common.constant.HeaderConstants.X_RATE_LIMIT_LIMIT)
                .isEqualTo("X-RateLimit-Limit");
        assertThat(com.cryptoexchange.common.constant.HeaderConstants.X_RATE_LIMIT_REMAINING)
                .isEqualTo("X-RateLimit-Remaining");
        assertThat(com.cryptoexchange.common.constant.HeaderConstants.X_RATE_LIMIT_RESET)
                .isEqualTo("X-RateLimit-Reset");
    }
}
