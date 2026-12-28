package com.cryptoexchange.gateway.apidocs;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.gateway.config.GatewayApiDocsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ApiDocsConfigurationValidatorTest {

    @Test
    @DisplayName("Should pass when both gateway.api-docs.enabled and scalar.enabled are false")
    void shouldPassWhenBothDisabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("scalar.enabled", "false");

        assertThatCode(
                        () ->
                                new ApiDocsConfigurationValidator(
                                        new GatewayApiDocsProperties(false), environment))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Should pass when both gateway.api-docs.enabled and scalar.enabled are true")
    void shouldPassWhenBothEnabled() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("scalar.enabled", "true");

        assertThatCode(
                        () ->
                                new ApiDocsConfigurationValidator(
                                        new GatewayApiDocsProperties(true), environment))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName(
            "Should fail fast when scalar.enabled is true while gateway.api-docs.enabled is false")
    void shouldFailFastWhenScalarEnabledAlone() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("scalar.enabled", "true");

        assertThatThrownBy(
                        () ->
                                new ApiDocsConfigurationValidator(
                                        new GatewayApiDocsProperties(false), environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.api-docs.enabled=false")
                .hasMessageContaining("scalar.enabled=true");
    }

    @Test
    @DisplayName(
            "Should fail fast when gateway.api-docs.enabled is true while scalar.enabled is false")
    void shouldFailFastWhenGatewayDocsEnabledAlone() {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("scalar.enabled", "false");

        assertThatThrownBy(
                        () ->
                                new ApiDocsConfigurationValidator(
                                        new GatewayApiDocsProperties(true), environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.api-docs.enabled=true")
                .hasMessageContaining("scalar.enabled=false");
    }

    @Test
    @DisplayName(
            "Should fail fast when scalar.enabled is missing (matchIfMissing=true) while gateway.api-docs.enabled is false")
    void shouldFailFastWhenScalarEnabledIsMissingAndGatewayDocsDisabled() {
        MockEnvironment environment = new MockEnvironment();

        assertThatThrownBy(
                        () ->
                                new ApiDocsConfigurationValidator(
                                        new GatewayApiDocsProperties(false), environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gateway.api-docs.enabled=false")
                .hasMessageContaining("scalar.enabled=true");
    }
}
