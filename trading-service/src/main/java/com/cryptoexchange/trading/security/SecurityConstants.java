package com.cryptoexchange.trading.security;

import java.util.List;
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

    /** Public path prefixes bypassed by the internal authentication filter. */
    public static final List<String> PUBLIC_PATH_PREFIXES =
            List.of("/pairs/", "/api/v1/trading/pairs/", "/actuator/");

    /** Ant-style public path patterns derived from {@link #PUBLIC_PATH_PREFIXES}. */
    public static final List<String> PUBLIC_PATH_PATTERNS =
            PUBLIC_PATH_PREFIXES.stream().map(prefix -> prefix + "**").toList();

    private SecurityConstants() {
        // Prevent instantiation of constant class
    }
}
