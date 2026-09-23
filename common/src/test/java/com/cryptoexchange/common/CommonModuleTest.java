package com.cryptoexchange.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CommonModuleTest {

    @Test
    @DisplayName("ObjectMapper registers JavaTimeModule successfully in common module")
    void shouldRegisterJavaTimeModuleOnObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());

        assertThat(mapper.getRegisteredModuleIds()).contains("jackson-datatype-jsr310");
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
