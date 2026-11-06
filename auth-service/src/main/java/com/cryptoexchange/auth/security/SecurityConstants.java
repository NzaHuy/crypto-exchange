package com.cryptoexchange.auth.security;

/** Constants used across authentication filters and security entry points. */
public final class SecurityConstants {

    /** Request attribute holding the resolved ErrorCode upon authentication filter failure. */
    public static final String AUTH_ERROR_CODE = "AUTH_ERROR_CODE";

    private SecurityConstants() {
        // Prevent instantiation of utility constant class
    }
}
