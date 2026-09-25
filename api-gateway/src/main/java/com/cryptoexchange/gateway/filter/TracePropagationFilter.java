package com.cryptoexchange.gateway.filter;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Global filter ensuring every request passing through the API Gateway carries a valid W3C
 * traceparent header to downstream microservices.
 */
@Component
public class TracePropagationFilter implements GlobalFilter, Ordered {

    private final Tracer tracer;
    private final Propagator propagator;

    public TracePropagationFilter(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String existingTraceparent = exchange.getRequest().getHeaders().getFirst("traceparent");
        if (existingTraceparent != null && !existingTraceparent.isBlank()) {
            return chain.filter(exchange);
        }

        Span span = tracer.currentSpan();
        boolean createdNew = false;
        if (span == null) {
            span = tracer.nextSpan().name("gateway-request").start();
            createdNew = true;
        }

        Span activeSpan = span;
        ServerHttpRequest.Builder requestBuilder = exchange.getRequest().mutate();

        try (Tracer.SpanInScope spanInScope = tracer.withSpan(activeSpan)) {
            propagator.inject(
                    activeSpan.context(),
                    requestBuilder,
                    (builder, key, value) -> {
                        if (builder != null) {
                            builder.headers(h -> h.set(key, value));
                        }
                    });
        }

        // Ensure W3C traceparent header is set cleanly on outgoing request
        String traceId = activeSpan.context().traceId();
        String spanId = activeSpan.context().spanId();
        if (traceId != null && spanId != null) {
            String traceparent = "00-" + traceId + "-" + spanId + "-01";
            requestBuilder.headers(h -> h.set("traceparent", traceparent));
        }

        ServerWebExchange mutatedExchange =
                exchange.mutate().request(requestBuilder.build()).build();
        boolean shouldClose = createdNew;

        return chain.filter(mutatedExchange)
                .doFinally(
                        signalType -> {
                            if (shouldClose) {
                                activeSpan.end();
                            }
                        });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
