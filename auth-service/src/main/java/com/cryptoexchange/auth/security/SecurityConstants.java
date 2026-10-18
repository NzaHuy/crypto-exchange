package com.cryptoexchange.auth.security;

/** Constants used across authentication filters and security entry points. */
public final class SecurityConstants {

    /** Request attribute holding the resolved ErrorCode upon authentication filter failure. */
    public static final String AUTH_ERROR_CODE = "AUTH_ERROR_CODE";

    /** Request attribute holding the custom failure message upon authentication filter failure. */
    public static final String AUTH_ERROR_MESSAGE = "AUTH_ERROR_MESSAGE";

    private SecurityConstants() {
        // Prevent instantiation of utility constant class
    }
}
