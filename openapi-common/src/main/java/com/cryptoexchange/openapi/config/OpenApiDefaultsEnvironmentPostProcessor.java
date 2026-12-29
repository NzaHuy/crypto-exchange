package com.cryptoexchange.openapi.config;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Registers fail-closed default Springdoc properties at lowest precedence so any service including
 * {@code openapi-common} disables API documentation endpoints unless explicitly enabled via {@code
 * API_DOCS_ENABLED=true} or {@code springdoc.api-docs.enabled=true}.
 */
public class OpenApiDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    private static final String PROPERTY_SOURCE_NAME = "openapiCommonDefaults";

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        Map<String, Object> defaults =
                Map.of(
                        "springdoc.api-docs.enabled",
                        "${API_DOCS_ENABLED:false}",
                        "springdoc.swagger-ui.enabled",
                        "false");
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
