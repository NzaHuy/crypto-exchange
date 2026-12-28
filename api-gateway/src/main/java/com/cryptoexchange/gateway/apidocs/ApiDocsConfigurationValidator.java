package com.cryptoexchange.gateway.apidocs;

import com.cryptoexchange.gateway.config.GatewayApiDocsProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Fail-fast startup guard preventing split-brain API documentation states where {@code
 * scalar.enabled} diverges from {@code gateway.api-docs.enabled}.
 */
@Component
public final class ApiDocsConfigurationValidator {

    public ApiDocsConfigurationValidator(
            GatewayApiDocsProperties apiDocsProperties, Environment environment) {
        boolean gatewayDocsEnabled = apiDocsProperties.enabled();
        boolean scalarEnabled = isScalarAutoConfigEnabled(environment);
        if (gatewayDocsEnabled != scalarEnabled) {
            throw new IllegalStateException(
                    "Inconsistent API docs configuration: gateway.api-docs.enabled="
                            + gatewayDocsEnabled
                            + " but scalar.enabled="
                            + scalarEnabled
                            + ". Configure both via API_DOCS_ENABLED or keep them aligned.");
        }
    }

    /**
     * Mirrors {@code ScalarWebFluxAutoConfiguration}'s {@code @ConditionalOnProperty(prefix =
     * "scalar", name = "enabled", havingValue = "true", matchIfMissing = true)} semantics exactly:
     * absent property resolves to {@code true}; any present value matches only if equal to {@code
     * "true"} (case-insensitive).
     */
    private static boolean isScalarAutoConfigEnabled(Environment environment) {
        String rawValue = environment.getProperty("scalar.enabled");
        if (rawValue == null) {
            return true;
        }
        return "true".equalsIgnoreCase(rawValue);
    }
}
