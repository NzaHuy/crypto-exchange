package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.constant.HeaderConstants;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Ingress WebFilter establishing distributed trace correlation identifier (X-Trace-Id) with
 * HIGHEST_PRECEDENCE before route matching or security filters execute.
 */
@Slf4j
@Component
public class TraceIdFilter implements WebFilter, Ordered {

    private static final Pattern VALID_TRACE_ID = Pattern.compile("^[a-zA-Z0-9_-]{8,64}$");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incomingTraceId =
                exchange.getRequest().getHeaders().getFirst(HeaderConstants.X_TRACE_ID);
        String traceId = resolveOrGenerateTraceId(incomingTraceId);

        // Ensure response headers contain X-Trace-Id for client visibility
        try {
            exchange.getResponse().getHeaders().set(HeaderConstants.X_TRACE_ID, traceId);
        } catch (UnsupportedOperationException ignored) {
            // Read-only headers fallback handled in beforeCommit
        }

        exchange.getResponse()
                .beforeCommit(
                        () -> {
                            if (!exchange.getResponse()
                                    .getHeaders()
                                    .containsKey(HeaderConstants.X_TRACE_ID)) {
                                exchange.getResponse()
                                        .getHeaders()
                                        .set(HeaderConstants.X_TRACE_ID, traceId);
                            }
                            return Mono.empty();
                        });

        // Forward X-Trace-Id in request headers to downstream services
        ServerHttpRequest mutatedRequest =
                exchange.getRequest().mutate().header(HeaderConstants.X_TRACE_ID, traceId).build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    private String resolveOrGenerateTraceId(String incomingTraceId) {
        if (incomingTraceId != null && !incomingTraceId.isBlank()) {
            String trimmed = incomingTraceId.trim();
            if (VALID_TRACE_ID.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
