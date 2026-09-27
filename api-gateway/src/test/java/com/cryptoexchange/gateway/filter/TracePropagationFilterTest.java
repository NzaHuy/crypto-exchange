package com.cryptoexchange.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

class TracePropagationFilterTest {

    @Test
    @DisplayName("Filter should create and inject traceparent header when none exists")
    void shouldCreateAndInjectTraceparentWhenNoneExists() {
        Tracer tracer = mock(Tracer.class);
        Propagator propagator = mock(Propagator.class);
        Span span = mock(Span.class);
        TraceContext traceContext = mock(TraceContext.class);
        Tracer.SpanInScope spanInScope = mock(Tracer.SpanInScope.class);

        when(tracer.nextSpan()).thenReturn(span);
        when(span.name(any())).thenReturn(span);
        when(span.start()).thenReturn(span);
        when(span.context()).thenReturn(traceContext);
        when(tracer.withSpan(span)).thenReturn(spanInScope);

        TracePropagationFilter filter = new TracePropagationFilter(tracer, propagator);

        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/test").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> filteredExchange = new AtomicReference<>();
        GatewayFilterChain chain =
                filterExchange -> {
                    filteredExchange.set(filterExchange);
                    return Mono.empty();
                };

        filter.filter(exchange, chain).block();

        assertThat(filteredExchange.get()).isNotNull();
        verify(propagator).inject(any(), any(), any());
        verify(spanInScope).close();
        verify(span).end();
    }

    @Test
    @DisplayName("Filter should extract incoming traceparent and inject updated context")
    void shouldExtractIncomingTraceparentAndInjectContext() {
        Tracer tracer = mock(Tracer.class);
        Propagator propagator = mock(Propagator.class);
        Span.Builder spanBuilder = mock(Span.Builder.class);
        Span span = mock(Span.class);
        TraceContext traceContext = mock(TraceContext.class);
        Tracer.SpanInScope spanInScope = mock(Tracer.SpanInScope.class);

        when(propagator.extract(any(), any())).thenReturn(spanBuilder);
        when(spanBuilder.name(any())).thenReturn(spanBuilder);
        when(spanBuilder.start()).thenReturn(span);
        when(span.context()).thenReturn(traceContext);
        when(tracer.withSpan(span)).thenReturn(spanInScope);

        TracePropagationFilter filter = new TracePropagationFilter(tracer, propagator);

        String existingTraceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        MockServerHttpRequest request =
                MockServerHttpRequest.get("/api/v1/test")
                        .header(HeaderConstants.TRACEPARENT, existingTraceparent)
                        .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);

        AtomicReference<ServerWebExchange> filteredExchange = new AtomicReference<>();
        GatewayFilterChain chain =
                filterExchange -> {
                    filteredExchange.set(filterExchange);
                    return Mono.empty();
                };

        filter.filter(exchange, chain).block();

        assertThat(filteredExchange.get()).isNotNull();
        verify(propagator).extract(any(), any());
        verify(propagator).inject(any(), any(), any());
        verify(spanInScope).close();
        verify(span).end();
    }
}
