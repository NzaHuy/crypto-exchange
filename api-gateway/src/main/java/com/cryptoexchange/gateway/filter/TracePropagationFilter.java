package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.constant.HeaderConstants;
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
 * Global filter ensuring every request passing through the API Gateway participates in distributed
 * tracing and carries a valid W3C traceparent header to downstream microservices.
 */
@Component
public class TracePropagationFilter implements GlobalFilter, Ordered {

    private static final String TRACEPARENT_HEADER = HeaderConstants.TRACEPARENT;
    private static final String SPAN_NAME = "gateway-request";

    private final Tracer tracer;
    private final Propagator propagator;

    public TracePropagationFilter(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String existingTraceparent = getHeader(request, TRACEPARENT_HEADER);
        Span span;
        if (existingTraceparent != null && !existingTraceparent.isBlank()) {
            Span.Builder spanBuilder = propagator.extract(request, this::getHeader);
            span = spanBuilder.name(SPAN_NAME).start();
        } else {
            span = tracer.nextSpan().name(SPAN_NAME).start();
        }

        ServerHttpRequest.Builder requestBuilder = request.mutate();
        propagator.inject(
                span.context(),
                requestBuilder,
                (builder, key, value) -> {
                    if (builder != null) {
                        builder.headers(headers -> headers.set(key, value));
                    }
                });

        ServerWebExchange mutatedExchange =
                exchange.mutate().request(requestBuilder.build()).build();

        try (Tracer.SpanInScope spanInScope = tracer.withSpan(span)) {
            return chain.filter(mutatedExchange)
                    .doOnError(span::error)
                    .doFinally(signalType -> span.end())
                    .contextCapture();
        }
    }

    private String getHeader(ServerHttpRequest request, String name) {
        return request.getHeaders().getFirst(name);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
