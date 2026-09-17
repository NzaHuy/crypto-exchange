package com.cryptoexchange.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CommonModuleTest {

    @Test
    @DisplayName("ObjectMapper registers JavaTimeModule successfully in common module")
    void shouldRegisterJavaTimeModuleOnObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());

        assertThat(mapper.getRegisteredModuleIds())
                .contains("jackson-datatype-jsr310");
    }
}
