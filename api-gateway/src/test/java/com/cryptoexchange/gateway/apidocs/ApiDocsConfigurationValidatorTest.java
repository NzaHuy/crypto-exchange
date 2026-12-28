package com.cryptoexchange.gateway.apidocs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.gateway.config.GatewayApiDocsProperties;
import com.scalar.maven.webflux.ScalarWebFluxAutoConfiguration;
import com.scalar.maven.webflux.ScalarWebFluxController;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;

class ApiDocsConfigurationValidatorTest {

    @Configuration
    @EnableConfigurationProperties(GatewayApiDocsProperties.class)
    static class TestConfig {}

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

    @ParameterizedTest
    @ValueSource(strings = {"false", "", "yes", "1"})
    @DisplayName(
            "Should fail fast when gateway.api-docs.enabled is true and scalar.enabled does not match ConditionalOnProperty havingValue='true'")
    void shouldFailFastWhenGatewayDocsEnabledAndScalarNotExplicitlyTrue(String scalarValue) {
        MockEnvironment environment = new MockEnvironment();
        environment.setProperty("scalar.enabled", scalarValue);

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

    @Test
    @DisplayName(
            "Should register ApiDocsEnvironmentPostProcessor in spring.factories and keep Scalar disabled without application.yml")
    void shouldLoadEnvironmentPostProcessorFromSpringFactoriesAndFailClosedInSpringContext()
            throws IOException {
        List<String> registeredPostProcessors = new ArrayList<>();
        Enumeration<URL> resources =
                getClass().getClassLoader().getResources("META-INF/spring.factories");
        while (resources.hasMoreElements()) {
            Properties props = new Properties();
            try (InputStream in = resources.nextElement().openStream()) {
                props.load(in);
            }
            String value = props.getProperty(EnvironmentPostProcessor.class.getName());
            if (value != null) {
                registeredPostProcessors.add(value);
            }
        }
        assertThat(registeredPostProcessors)
                .anySatisfy(
                        entry ->
                                assertThat(entry)
                                        .contains(ApiDocsEnvironmentPostProcessor.class.getName()));

        new ReactiveWebApplicationContextRunner()
                .withInitializer(
                        ctx ->
                                new ApiDocsEnvironmentPostProcessor()
                                        .postProcessEnvironment(
                                                ctx.getEnvironment(), new SpringApplication()))
                .withConfiguration(AutoConfigurations.of(ScalarWebFluxAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class, ApiDocsConfigurationValidator.class)
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context).doesNotHaveBean(ScalarWebFluxController.class);
                        });
    }

    @Test
    @DisplayName(
            "Should fail Spring context startup when scalar.enabled diverges from gateway flag")
    void shouldFailSpringContextStartupOnSplitBrainConfig() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ScalarWebFluxAutoConfiguration.class))
                .withUserConfiguration(TestConfig.class, ApiDocsConfigurationValidator.class)
                .withPropertyValues("gateway.api-docs.enabled=false", "scalar.enabled=true")
                .run(
                        context -> {
                            assertThat(context).hasFailed();
                            assertThat(context.getStartupFailure())
                                    .hasRootCauseInstanceOf(IllegalStateException.class)
                                    .hasRootCauseMessage(
                                            "Inconsistent API docs configuration: gateway.api-docs.enabled=false"
                                                    + " but scalar.enabled=true. Configure both via API_DOCS_ENABLED"
                                                    + " or keep them aligned.");
                        });
    }
}
