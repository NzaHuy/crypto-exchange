package com.cryptoexchange.trading.security;

import java.util.Set;

/** Centralized security constants for trading-service filter chain and authorization rules. */
public final class SecurityConstants {

    /** Request attribute key used to pass specific ErrorCode to the authentication entry point. */
    public static final String AUTH_ERROR_CODE = "AUTH_ERROR_CODE";

    /** Public exact path set permitted without authentication. */
    public static final Set<String> PUBLIC_EXACT_PATHS =
            Set.of(
                    "/pairs",
                    "/api/v1/trading/pairs",
                    "/actuator/health",
                    "/actuator/info",
                    "/actuator/prometheus");

    private SecurityConstants() {
        // Prevent instantiation of constant class
    }
}
