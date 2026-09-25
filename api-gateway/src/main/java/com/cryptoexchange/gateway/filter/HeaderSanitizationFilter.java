package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.constant.HeaderConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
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
@Slf4j
@Component
public class HeaderSanitizationFilter implements WebFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        boolean hasSpoofedUserId =
                exchange.getRequest().getHeaders().containsKey(HeaderConstants.X_USER_ID);
        boolean hasSpoofedUserRole =
                exchange.getRequest().getHeaders().containsKey(HeaderConstants.X_USER_ROLE);

        if (hasSpoofedUserId || hasSpoofedUserRole) {
            log.warn(
                    "Stripping spoofed identity headers from client {}: X-User-Id={}, X-User-Role={}",
                    exchange.getRequest().getRemoteAddress(),
                    hasSpoofedUserId,
                    hasSpoofedUserRole);

            ServerHttpRequest sanitizedRequest =
                    exchange.getRequest()
                            .mutate()
                            .headers(
                                    httpHeaders -> {
                                        httpHeaders.remove(HeaderConstants.X_USER_ID);
                                        httpHeaders.remove(HeaderConstants.X_USER_ROLE);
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
