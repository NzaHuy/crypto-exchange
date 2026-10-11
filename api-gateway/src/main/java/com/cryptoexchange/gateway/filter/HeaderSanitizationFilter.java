package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.constant.HeaderConstants;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Perimeter defense WebFilter stripping sensitive internal identity headers (X-User-Id,
 * X-User-Role) from incoming external requests to prevent identity spoofing across downstream
 * services.
 */
@Component
public class HeaderSanitizationFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(HeaderSanitizationFilter.class);

    public static final String X_ORIGINAL_URL = HeaderConstants.X_ORIGINAL_URL;
    public static final String X_REWRITE_URL = HeaderConstants.X_REWRITE_URL;
    public static final String X_FORWARDED_PREFIX = HeaderConstants.X_FORWARDED_PREFIX;

    private static final List<String> SENSITIVE_HEADERS =
            List.of(
                    HeaderConstants.X_USER_ID,
                    HeaderConstants.X_USER_ROLE,
                    HeaderConstants.X_ORIGINAL_URL,
                    HeaderConstants.X_REWRITE_URL,
                    HeaderConstants.X_FORWARDED_PREFIX);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpHeaders headers = exchange.getRequest().getHeaders();
        List<String> foundHeaders = new ArrayList<>();
        for (String headerName : SENSITIVE_HEADERS) {
            if (headers.containsKey(headerName)) {
                foundHeaders.add(headerName);
            }
        }

        if (!foundHeaders.isEmpty()) {
            log.warn(
                    "Stripping sensitive/spoofed headers from client {}: {}",
                    exchange.getRequest().getRemoteAddress(),
                    foundHeaders);

            ServerHttpRequest sanitizedRequest =
                    exchange.getRequest()
                            .mutate()
                            .headers(
                                    httpHeaders -> {
                                        for (String headerName : foundHeaders) {
                                            httpHeaders.remove(headerName);
                                        }
                                    })
                            .build();

            return chain.filter(exchange.mutate().request(sanitizedRequest).build());
        }

        return chain.filter(exchange);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }
}
