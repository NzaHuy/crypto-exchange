package com.cryptoexchange.openapi.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "openapi")
public record OpenApiProperties(
        String title,
        String description,
        String version,
        String gatewayPrefix,
        SecurityProperties security,
        InternalProperties internal,
        List<ServerProperties> servers) {

    public static final List<ServerProperties> DEFAULT_EXTERNAL_SERVERS =
            List.of(
                    new ServerProperties("/", "API Gateway (current origin)"),
                    new ServerProperties("http://localhost:8080", "Local API Gateway"));

    public OpenApiProperties {
        title = (title == null || title.isBlank()) ? "Crypto Exchange API" : title.trim();
        description = description == null ? "" : description.trim();
        version = (version == null || version.isBlank()) ? "v1" : version.trim();
        gatewayPrefix = normalizeGatewayPrefix(gatewayPrefix);
        security = security == null ? new SecurityProperties(true) : security;
        internal = internal == null ? new InternalProperties(false) : internal;
        servers =
                (servers == null || servers.isEmpty())
                        ? DEFAULT_EXTERNAL_SERVERS
                        : List.copyOf(servers);
    }

    @Override
    public List<ServerProperties> servers() {
        return List.copyOf(servers);
    }

    private static String normalizeGatewayPrefix(String rawPrefix) {
        if (rawPrefix == null || rawPrefix.isBlank()) {
            throw new IllegalStateException(
                    "openapi.gateway-prefix must be configured when API docs are enabled");
        }
        String trimmed = rawPrefix.trim();
        if (!trimmed.startsWith("/")) {
            throw new IllegalStateException(
                    "openapi.gateway-prefix must start with '/' (was: " + rawPrefix + ")");
        }
        String normalized = trimmed.replaceAll("/+$", "");
        if (normalized.isEmpty()) {
            throw new IllegalStateException(
                    "openapi.gateway-prefix must not be root '/' (was: " + rawPrefix + ")");
        }
        return normalized;
    }

    public record SecurityProperties(@DefaultValue("true") boolean bearerAuthEnabled) {}

    public record InternalProperties(@DefaultValue("false") boolean enabled) {}

    public record ServerProperties(String url, String description) {}
}
