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
        // Match ScalarWebFluxAutoConfiguration's matchIfMissing=true semantics so an absent
        // scalar.enabled property is treated as enabled when checking for split-brain states.
        boolean scalarEnabled =
                environment.getProperty("scalar.enabled", Boolean.class, Boolean.TRUE);
        if (gatewayDocsEnabled != scalarEnabled) {
            throw new IllegalStateException(
                    "Inconsistent API docs configuration: gateway.api-docs.enabled="
                            + gatewayDocsEnabled
                            + " but scalar.enabled="
                            + scalarEnabled
                            + ". Configure both via API_DOCS_ENABLED or keep them aligned.");
        }
    }
}
