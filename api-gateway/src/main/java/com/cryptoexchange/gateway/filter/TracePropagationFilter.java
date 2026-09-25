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
 * Global filter ensuring every request passing through the API Gateway participates in distributed
 * tracing and carries a valid W3C traceparent header to downstream microservices.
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
        Span span;
        if (existingTraceparent != null && !existingTraceparent.isBlank()) {
            Span.Builder spanBuilder =
                    propagator.extract(
                            exchange.getRequest(),
                            (carrier, key) -> carrier.getHeaders().getFirst(key));
            span = spanBuilder.name("gateway-request").start();
        } else {
            span = tracer.nextSpan().name("gateway-request").start();
        }

        ServerHttpRequest.Builder requestBuilder = exchange.getRequest().mutate();
        propagator.inject(
                span.context(),
                requestBuilder,
                (builder, key, value) -> {
                    if (builder != null) {
                        builder.header(key, value);
                    }
                });

        exchange.getAttributes().put("MICROMETER_TRACE_SPAN", span);

        ServerWebExchange mutatedExchange =
                exchange.mutate().request(requestBuilder.build()).build();

        return chain.filter(mutatedExchange)
                .doOnError(span::error)
                .doFinally(signalType -> span.end())
                .contextWrite(context -> context.put(Span.class, span));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
