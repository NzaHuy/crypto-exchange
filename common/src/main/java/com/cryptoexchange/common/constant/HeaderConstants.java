package com.cryptoexchange.common.constant;

/** Standard HTTP header name constants used across API Gateway and microservices. */
public final class HeaderConstants {

    /** Gateway-verified user identity header passed to downstream internal services. */
    public static final String X_USER_ID = "X-User-Id";

    /** Gateway-verified user role header (e.g. USER, ADMIN) passed downstream. */
    public static final String X_USER_ROLE = "X-User-Role";

    /** Distributed tracing identifier header propagated across HTTP calls. */
    public static final String X_TRACE_ID = "X-Trace-Id";

    /** Standard HTTP Authorization header. */
    public static final String AUTHORIZATION = "Authorization";

    /** Rate limit maximum requests quota header returned by API Gateway. */
    public static final String X_RATE_LIMIT_LIMIT = "X-RateLimit-Limit";

    /** Rate limit remaining requests quota header returned by API Gateway. */
    public static final String X_RATE_LIMIT_REMAINING = "X-RateLimit-Remaining";

    /** Rate limit reset epoch timestamp/seconds header returned by API Gateway. */
    public static final String X_RATE_LIMIT_RESET = "X-RateLimit-Reset";

    /** Standard W3C distributed tracing context propagation header. */
    public static final String TRACEPARENT = "traceparent";

    /** Reverse proxy original URL override header stripped at API Gateway. */
    public static final String X_ORIGINAL_URL = "X-Original-URL";

    /** Reverse proxy rewrite URL override header stripped at API Gateway. */
    public static final String X_REWRITE_URL = "X-Rewrite-URL";

    /** Reverse proxy forwarded prefix header stripped at API Gateway. */
    public static final String X_FORWARDED_PREFIX = "X-Forwarded-Prefix";

    private HeaderConstants() {
        // Prevent instantiation of constant utility class
    }
}
