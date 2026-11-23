package com.cryptoexchange.gateway.ratelimit;

import com.cryptoexchange.common.constant.HeaderConstants;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Resolves user identity directly from the verified X-User-Id header (injected upstream by
 * JwtGatekeeperFilter) for optimal O(1) performance.
 */
@Component("userKeyResolver")
public class UserKeyResolver implements KeyResolver {

    @Override
    public Mono<String> resolve(ServerWebExchange exchange) {
        String userId = exchange.getRequest().getHeaders().getFirst(HeaderConstants.X_USER_ID);
        if (userId == null || userId.isBlank()) {
            return Mono.empty();
        }
        return Mono.just(userId.trim());
    }
}
