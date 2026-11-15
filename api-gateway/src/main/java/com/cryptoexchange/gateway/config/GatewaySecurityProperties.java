package com.cryptoexchange.gateway.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration properties governing API Gateway security, perimeter defense, and public endpoint
 * whitelist bypasses.
 *
 * @param publicEndpoints list of URL patterns that bypass perimeter JWT authentication
 */
@ConfigurationProperties(prefix = "gateway.security")
public record GatewaySecurityProperties(
        @DefaultValue({
                    "/api/v1/auth/login",
                    "/api/v1/auth/register",
                    "/api/v1/auth/refresh",
                    "/register",
                    "/refresh",
                    "/api/v1/market/**",
                    "/api/v1/trading/pairs/**",
                    "/ws",
                    "/actuator/**"
                })
                List<String> publicEndpoints) {

    public GatewaySecurityProperties {
        publicEndpoints = publicEndpoints != null ? List.copyOf(publicEndpoints) : List.of();
    }

    @Override
    public List<String> publicEndpoints() {
        return publicEndpoints != null ? List.copyOf(publicEndpoints) : List.of();
    }
}
