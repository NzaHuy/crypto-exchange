package com.cryptoexchange.gateway.config;

import java.util.Set;
import org.springframework.http.HttpMethod;

/**
 * Canonical exact-match paths for the self-hosted Scalar UI and downstream OpenAPI spec proxy
 * routes. Single source of truth shared across routing, perimeter authentication, and security
 * headers.
 */
public final class ApiDocsPaths {

    public static final String DOCS_PATH = "/docs";
    public static final String DOCS_TRAILING_SLASH_PATH = "/docs/";
    public static final String SCALAR_JS_PATH = "/docs/scalar.js";
    public static final String DOWNSTREAM_EXTERNAL_SPEC_PATH = "/v3/api-docs/external";

    public static final String AUTH_SPEC_PATH = "/v3/api-docs/auth";
    public static final String TRADING_SPEC_PATH = "/v3/api-docs/trading";
    public static final String WALLET_SPEC_PATH = "/v3/api-docs/wallet";
    public static final String MARKET_DATA_SPEC_PATH = "/v3/api-docs/market-data";

    public static final Set<String> PUBLIC_GET_PATHS =
            Set.of(
                    DOCS_PATH,
                    DOCS_TRAILING_SLASH_PATH,
                    SCALAR_JS_PATH,
                    AUTH_SPEC_PATH,
                    TRADING_SPEC_PATH,
                    WALLET_SPEC_PATH,
                    MARKET_DATA_SPEC_PATH);

    private ApiDocsPaths() {
        // Constants utility class
    }

    /**
     * Returns {@code true} only for exact canonical {@code GET} requests targeting one of the
     * whitelisted API documentation paths (rejecting non-GET methods, matrix parameters, duplicate
     * slashes, dot segments, and encoded path variants).
     */
    public static boolean isExactPublicGetRequest(
            HttpMethod method, String rawPath, String canonicalPath) {
        return HttpMethod.GET.equals(method)
                && rawPath != null
                && rawPath.equals(canonicalPath)
                && PUBLIC_GET_PATHS.contains(canonicalPath);
    }
}
