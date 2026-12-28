package com.cryptoexchange.gateway.apidocs;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Defense-in-depth {@link EnvironmentPostProcessor} injecting lowest-precedence fail-closed
 * defaults for API documentation properties. Neutralizes Scalar's {@code matchIfMissing = true}
 * auto-configuration default even if YAML configuration is omitted or overridden.
 */
public class ApiDocsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    private static final String PROPERTY_SOURCE_NAME = "apiDocsFailClosedDefaults";

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> defaults =
                Map.of(
                        "gateway.api-docs.enabled", "${API_DOCS_ENABLED:false}",
                        "scalar.enabled", "${gateway.api-docs.enabled:${API_DOCS_ENABLED:false}}",
                        "scalar.actuator-enabled", "false");
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
