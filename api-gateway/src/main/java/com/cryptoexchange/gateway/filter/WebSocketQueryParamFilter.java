package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.gateway.error.ErrorResponseRenderer;
import java.util.Locale;
import java.util.Set;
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
 * Perimeter WebFilter that rejects WebSocket handshake requests carrying sensitive credential query
 * parameters on {@code /ws}, enforcing in-band {@code AUTH} message authentication and preventing
 * token leakage into proxy logs and browser history.
 */
@Component
public class WebSocketQueryParamFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(WebSocketQueryParamFilter.class);
    private static final String WS_PATH = "/ws";
    private static final Set<String> FORBIDDEN_CREDENTIAL_PARAMS =
            Set.of("token", "access_token", "jwt", "auth", "authorization");
    private static final String REJECTION_MESSAGE =
            "Authentication tokens must not be sent in WebSocket URL query parameters; send an"
                    + " AUTH message after connecting instead";

    private final ErrorResponseRenderer errorResponseRenderer;

    public WebSocketQueryParamFilter(ErrorResponseRenderer errorResponseRenderer) {
        this.errorResponseRenderer = errorResponseRenderer;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String rawPath = exchange.getRequest().getPath().value();
        String canonicalPath = PathCanonicalizer.canonicalize(rawPath);
        if (!WS_PATH.equals(canonicalPath)) {
            return chain.filter(exchange);
        }

        for (String paramName : exchange.getRequest().getQueryParams().keySet()) {
            if (paramName != null
                    && FORBIDDEN_CREDENTIAL_PARAMS.contains(paramName.toLowerCase(Locale.ROOT))) {
                log.warn(
                        "Rejected WebSocket handshake on {} containing forbidden credential query"
                                + " parameter '{}'",
                        canonicalPath,
                        paramName);
                return errorResponseRenderer.render(
                        exchange,
                        HttpStatus.BAD_REQUEST,
                        ErrorCode.INVALID_INPUT,
                        REJECTION_MESSAGE);
            }
        }

        return chain.filter(exchange);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 4;
    }
}
