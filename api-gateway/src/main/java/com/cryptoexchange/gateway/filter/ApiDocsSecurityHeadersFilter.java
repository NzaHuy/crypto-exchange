package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.gateway.config.ApiDocsPaths;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Defensive response header WebFilter for API documentation UI, self-hosted Scalar bundle, and
 * proxied OpenAPI spec endpoints. Registered conditionally only when {@code
 * gateway.api-docs.enabled=true}.
 */
public class ApiDocsSecurityHeadersFilter implements WebFilter, Ordered {

    private static final String HEADER_X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    private static final String HEADER_X_FRAME_OPTIONS = "X-Frame-Options";
    private static final String HEADER_REFERRER_POLICY = "Referrer-Policy";

    private static final String VALUE_NOSNIFF = "nosniff";
    private static final String VALUE_DENY = "DENY";
    private static final String VALUE_NO_REFERRER = "no-referrer";
    private static final String CACHE_NO_STORE = "no-store";
    private static final String CACHE_SCALAR_JS = "public, max-age=3600";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String rawPath = exchange.getRequest().getURI().getRawPath();
        String canonicalPath =
                PathCanonicalizer.canonicalize(exchange.getRequest().getPath().value());
        if (!ApiDocsPaths.isExactPublicGetRequest(
                exchange.getRequest().getMethod(), rawPath, canonicalPath)) {
            return chain.filter(exchange);
        }

        exchange.getResponse()
                .beforeCommit(
                        () -> {
                            applyHeaders(exchange.getResponse(), canonicalPath);
                            return Mono.empty();
                        });

        return chain.filter(exchange);
    }

    private void applyHeaders(ServerHttpResponse response, String canonicalPath) {
        HttpHeaders headers = response.getHeaders();
        headers.set(HEADER_X_CONTENT_TYPE_OPTIONS, VALUE_NOSNIFF);
        headers.set(HEADER_X_FRAME_OPTIONS, VALUE_DENY);
        headers.set(HEADER_REFERRER_POLICY, VALUE_NO_REFERRER);
        HttpStatusCode status = response.getStatusCode();
        boolean cacheableScalarJs =
                ApiDocsPaths.SCALAR_JS_PATH.equals(canonicalPath)
                        && status != null
                        && status.is2xxSuccessful();
        headers.set(
                HttpHeaders.CACHE_CONTROL, cacheableScalarJs ? CACHE_SCALAR_JS : CACHE_NO_STORE);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }
}
