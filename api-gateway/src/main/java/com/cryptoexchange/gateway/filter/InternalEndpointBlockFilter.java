package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Defense-in-depth WebFilter blocking any requests targeting internal endpoints at the API Gateway
 * before route matching or handler mapping occurs.
 */
@Component
public class InternalEndpointBlockFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(InternalEndpointBlockFilter.class);

    private static final String INTERNAL_PATH_PREFIX = "/internal";
    private static final String INTERNAL_PATH_SEGMENT = "/internal/";
    private static final Pattern MATRIX_PARAM_PATTERN = Pattern.compile(";[^/]*");
    private static final Pattern SERVICE_INTERNAL_ROOT_PATTERN =
            Pattern.compile("^/api/v[0-9]+/[^/]+/internal$");

    private final ErrorResponseRenderer errorResponseRenderer;

    public InternalEndpointBlockFilter(ErrorResponseRenderer errorResponseRenderer) {
        this.errorResponseRenderer = errorResponseRenderer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String normalizedPath = exchange.getRequest().getPath().value();
        String rawPath = exchange.getRequest().getURI().getRawPath();

        if (isInternalPath(normalizedPath) || isInternalPath(rawPath)) {
            log.warn(
                    "Blocked request to internal endpoint. Path: {}, Client: {}",
                    normalizedPath,
                    exchange.getRequest().getRemoteAddress());
            return blockInternalAccess(exchange);
        }

        return chain.filter(exchange);
    }

    private boolean isInternalPath(String path) {
        if (path == null) {
            return false;
        }
        String sanitized = sanitizePath(path);
        return sanitized.equals(INTERNAL_PATH_PREFIX)
                || sanitized.contains(INTERNAL_PATH_SEGMENT)
                || SERVICE_INTERNAL_ROOT_PATTERN.matcher(sanitized).matches();
    }

    private String sanitizePath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return MATRIX_PARAM_PATTERN.matcher(lower).replaceAll("");
    }

    private Mono<Void> blockInternalAccess(ServerWebExchange exchange) {
        return errorResponseRenderer.render(
                exchange,
                HttpStatus.FORBIDDEN,
                ErrorCode.FORBIDDEN,
                "Access to internal endpoints is blocked at API Gateway");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}
