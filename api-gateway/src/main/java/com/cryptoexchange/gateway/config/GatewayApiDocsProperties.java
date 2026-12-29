package com.cryptoexchange.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties governing API Gateway API documentation exposure.
 *
 * @param enabled whether Scalar UI, OpenAPI proxy routes, and docs allowlist are enabled (defaults
 *     to {@code false} for fail-closed production security)
 */
@ConfigurationProperties(prefix = "gateway.api-docs")
public record GatewayApiDocsProperties(@DefaultValue("false") boolean enabled) {}
