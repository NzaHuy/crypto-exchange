package com.cryptoexchange.openapi.annotation;

/**
 * Shared OpenAPI metadata constants for keyset cursor pagination query parameters ({@code cursor}
 * and {@code limit}), reusable inside {@code @Parameter} and {@code @Parameters} declarations.
 */
public final class PaginationParameters {

    public static final String CURSOR_NAME = "cursor";
    public static final String CURSOR_DESCRIPTION =
            "Opaque keyset pagination cursor returned in pagination.nextCursor";
    public static final String CURSOR_EXAMPLE = "eyJjcmVhdGVkQXQiOiIyMDI2LTEyLTMwVDAwOjAwOjAwWiJ9";

    public static final String LIMIT_NAME = "limit";
    public static final String LIMIT_DESCRIPTION = "Maximum number of items to return per page";
    public static final String LIMIT_EXAMPLE = "20";

    private PaginationParameters() {}
}
