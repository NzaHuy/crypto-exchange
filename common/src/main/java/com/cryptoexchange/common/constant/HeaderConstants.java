package com.cryptoexchange.common.constant;

/** Standard HTTP header name constants used across API Gateway and microservices. */
public final class HeaderConstants {

    /** Gateway-verified user identity header passed to downstream internal services. */
    public static final String X_USER_ID = "X-User-Id";

    /** Gateway-verified user role header (e.g. USER, ADMIN) passed downstream. */
    public static final String X_USER_ROLE = "X-User-Role";

    /** Distributed tracing identifier header propagated across HTTP calls. */
    public static final String X_TRACE_ID = "X-Trace-Id";

    /** Standard W3C distributed tracing context propagation header. */
    public static final String TRACEPARENT = "traceparent";

    /** Standard HTTP Authorization header. */
    public static final String AUTHORIZATION = "Authorization";

    /** Standard prefix for Bearer tokens in Authorization header. */
    public static final String BEARER_PREFIX = "Bearer ";

    /** Rate limit maximum requests quota header returned by API Gateway. */
    public static final String X_RATE_LIMIT_LIMIT = "X-RateLimit-Limit";

    /** Rate limit remaining requests quota header returned by API Gateway. */
    public static final String X_RATE_LIMIT_REMAINING = "X-RateLimit-Remaining";

    /** Rate limit reset epoch timestamp/seconds header returned by API Gateway. */
    public static final String X_RATE_LIMIT_RESET = "X-RateLimit-Reset";

    private HeaderConstants() {
        // Prevent instantiation of constant utility class
    }
}
