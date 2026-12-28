package com.cryptoexchange.gateway.apidocs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

class ApiDocsEnvironmentPostProcessorTest {

    private final ApiDocsEnvironmentPostProcessor postProcessor =
            new ApiDocsEnvironmentPostProcessor();

    @Test
    @DisplayName("Should default gateway API docs, Scalar UI, and Scalar actuator to false")
    void shouldDefaultApiDocsAndScalarToFailClosed() {
        MockEnvironment environment = new MockEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("gateway.api-docs.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("scalar.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("scalar.actuator-enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("Should enable both gateway API docs and Scalar when API_DOCS_ENABLED is true")
    void shouldEnableBothWhenApiDocsEnvVarIsTrue() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("API_DOCS_ENABLED", "true");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("gateway.api-docs.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("scalar.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("scalar.actuator-enabled", Boolean.class)).isFalse();
    }

    @Test
    @DisplayName("Should not override explicit higher-precedence property values")
    void shouldRespectHigherPrecedenceOverrides() {
        MockEnvironment environment = new MockEnvironment();
        environment
                .getPropertySources()
                .addFirst(
                        new MapPropertySource(
                                "explicitTestProperties",
                                Map.of("gateway.api-docs.enabled", "true")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("gateway.api-docs.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("scalar.enabled", Boolean.class)).isTrue();
    }
}
