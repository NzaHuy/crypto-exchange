package com.cryptoexchange.auth.security;

import java.util.List;
import java.util.Set;

/** Constants used across authentication filters and security entry points. */
public final class SecurityConstants {

    /** Request attribute holding the resolved ErrorCode upon authentication filter failure. */
    public static final String AUTH_ERROR_CODE = "AUTH_ERROR_CODE";

    /** Exact URL paths bypassed by InternalAuthenticationFilter. */
    public static final Set<String> PUBLIC_EXACT_PATHS =
            Set.of("/register", "/login", "/refresh", "/api/v1/auth/refresh", "/actuator");

    /** URL path matchers permitted without authentication in SecurityConfig. */
    public static final List<String> PUBLIC_MATCHERS =
            java.util.stream.Stream.concat(
                            PUBLIC_EXACT_PATHS.stream(), java.util.stream.Stream.of("/actuator/**"))
                    .toList();

    private SecurityConstants() {
        // Prevent instantiation of utility constant class
    }
}
