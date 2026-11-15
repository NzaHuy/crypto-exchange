package com.cryptoexchange.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.constant.KafkaTopicConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CommonModuleTest {

    @Test
    @DisplayName("KafkaTopicConstants defines canonical topics and resolves DLT topic names")
    void shouldResolveKafkaTopicConstantsAndDlt() {
        assertThat(KafkaTopicConstants.ORDER_COMMANDS).isEqualTo("trading.order-commands");
        assertThat(KafkaTopicConstants.ORDER_EVENTS).isEqualTo("trading.order-events");
        assertThat(KafkaTopicConstants.TRADES).isEqualTo("trading.trades");
        assertThat(KafkaTopicConstants.MARKET_DATA_TICKS).isEqualTo("marketdata.ticks");
        assertThat(KafkaTopicConstants.dltTopic("trading.order-commands"))
                .isEqualTo("trading.order-commands.DLT");
    }

    @Test
    @DisplayName("HeaderConstants defines correct rate limiting and identity headers")
    void shouldDefineCorrectHeaderConstants() {
        assertThat(HeaderConstants.X_USER_ID).isEqualTo("X-User-Id");
        assertThat(HeaderConstants.X_USER_ROLE).isEqualTo("X-User-Role");
        assertThat(HeaderConstants.X_TRACE_ID).isEqualTo("X-Trace-Id");
        assertThat(HeaderConstants.X_RATE_LIMIT_LIMIT).isEqualTo("X-RateLimit-Limit");
        assertThat(HeaderConstants.X_RATE_LIMIT_REMAINING).isEqualTo("X-RateLimit-Remaining");
        assertThat(HeaderConstants.X_RATE_LIMIT_RESET).isEqualTo("X-RateLimit-Reset");
    }
}
