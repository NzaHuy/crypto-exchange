package com.cryptoexchange.wallet.security;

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
    @DisplayName("Should return valid X-Trace-Id header from request")
    void resolveTraceId_validHeader_returnsHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HeaderConstants.X_TRACE_ID, "trace-abc-123_456");

        String traceId = TraceIdResolver.resolveTraceId(request, null);

        assertThat(traceId).isEqualTo("trace-abc-123_456");
    }

    @Test
    @DisplayName("Should reject malformed X-Trace-Id header and fallback to tracer")
    @SuppressWarnings("unchecked")
    void resolveTraceId_malformedHeader_fallsBackToTracer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HeaderConstants.X_TRACE_ID, "invalid trace ID with spaces!@#$");

        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);

        when(context.traceId()).thenReturn("tracer-span-id-12345");
        when(span.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);

        ObjectProvider<Tracer> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(tracer);

        String traceId = TraceIdResolver.resolveTraceId(request, provider);

        assertThat(traceId).isEqualTo("tracer-span-id-12345");
    }

    @Test
    @DisplayName(
            "Should extract traceId from W3C traceparent header when X-Trace-Id and Tracer are absent")
    @SuppressWarnings("unchecked")
    void resolveTraceId_traceparentHeader_returnsExtractedTraceId() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(
                HeaderConstants.TRACEPARENT,
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

        ObjectProvider<Tracer> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);

        String traceId = TraceIdResolver.resolveTraceId(request, provider);

        assertThat(traceId).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    @DisplayName("Should fallback to random UUID when no headers or active span exist")
    void resolveTraceId_noContext_returnsGeneratedUUID() {
        MockHttpServletRequest request = new MockHttpServletRequest();

        String traceId = TraceIdResolver.resolveTraceId(request, null);

        assertThat(traceId).isNotNull().hasSize(32).matches("^[a-f0-9]{32}$");
    }
}
