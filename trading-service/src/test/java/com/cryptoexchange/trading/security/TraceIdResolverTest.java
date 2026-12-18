package com.cryptoexchange.trading.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;

class TraceIdResolverTest {

    @Test
    @DisplayName("Resolves safe X-Trace-Id header first")
    void shouldPreferSafeXTraceIdHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HeaderConstants.X_TRACE_ID, "trace_abc-123");

        assertThat(TraceIdResolver.resolveTraceId(request, null)).isEqualTo("trace_abc-123");
    }

    @Test
    @DisplayName("Falls back to Micrometer Tracer span when X-Trace-Id is absent or unsafe")
    @SuppressWarnings("unchecked")
    void shouldFallbackToTracerSpan() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HeaderConstants.X_TRACE_ID, "unsafe/value!");

        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(context.traceId()).thenReturn("0123456789abcdef0123456789abcdef");
        when(span.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);

        ObjectProvider<Tracer> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(tracer);

        assertThat(TraceIdResolver.resolveTraceId(request, provider))
                .isEqualTo("0123456789abcdef0123456789abcdef");
    }

    @Test
    @DisplayName("Extracts 32-hex trace ID from W3C traceparent header")
    void shouldExtractTraceparent() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(
                HeaderConstants.TRACEPARENT,
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        assertThat(TraceIdResolver.resolveTraceId(request, null))
                .isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    @DisplayName("Generates 32-character fallback UUID when no trace context is present")
    void shouldGenerateFallbackUuid() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String resolved = TraceIdResolver.resolveTraceId(request, null);

        assertThat(resolved).hasSize(32).doesNotContain("-");
    }

    @Test
    @DisplayName("Formats sampled and unsampled W3C traceparent from active Micrometer span")
    void shouldResolveCurrentTraceparentFromActiveSpan() {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(context.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");
        when(context.spanId()).thenReturn("00f067aa0ba902b7");
        when(context.sampled()).thenReturn(true);
        when(span.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);

        assertThat(TraceIdResolver.resolveCurrentTraceparent(tracer))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        when(context.sampled()).thenReturn(false);
        assertThat(TraceIdResolver.resolveCurrentTraceparent(tracer))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00");
    }

    @Test
    @DisplayName("Returns null traceparent when tracer, span, or IDs are missing or malformed")
    void shouldReturnNullTraceparentWhenMissingOrInvalid() {
        assertThat(TraceIdResolver.resolveCurrentTraceparent(null)).isNull();

        Tracer tracer = mock(Tracer.class);
        when(tracer.currentSpan()).thenReturn(null);
        assertThat(TraceIdResolver.resolveCurrentTraceparent(tracer)).isNull();

        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(context.traceId()).thenReturn("short");
        when(context.spanId()).thenReturn("00f067aa0ba902b7");
        when(span.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);
        assertThat(TraceIdResolver.resolveCurrentTraceparent(tracer)).isNull();
    }
}
