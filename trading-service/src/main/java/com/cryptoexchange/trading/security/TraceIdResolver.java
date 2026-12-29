package com.cryptoexchange.trading.security;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.util.TraceIdUtils;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;

/** Utility for extracting or generating distributed trace identifiers across HTTP boundaries. */
public final class TraceIdResolver {

    private TraceIdResolver() {}

    /**
     * Resolves the distributed trace ID for an incoming HTTP request, caching the resolved value as
     * a request attribute so logs and response bodies share the same identifier.
     *
     * @param request current HTTP request
     * @param tracerProvider provider for distributed tracer
     * @return safe non-blank trace ID string
     */
    public static String resolveTraceId(
            HttpServletRequest request, ObjectProvider<Tracer> tracerProvider) {
        Object cached = request.getAttribute(HeaderConstants.X_TRACE_ID);
        if (cached instanceof String s && !s.isBlank()) {
            return s;
        }
        String resolved = TraceIdUtils.sanitize(request.getHeader(HeaderConstants.X_TRACE_ID));
        if (resolved == null) {
            resolved = extractSpanTraceId(tracerProvider);
        }
        if (resolved == null) {
            resolved =
                    TraceIdUtils.extractFromTraceparent(
                            request.getHeader(HeaderConstants.TRACEPARENT));
        }
        if (resolved == null) {
            resolved = TraceIdUtils.randomTraceId();
        }
        request.setAttribute(HeaderConstants.X_TRACE_ID, resolved);
        return resolved;
    }

    /**
     * Formats the active Micrometer span context as a W3C {@code traceparent} header value, or
     * returns {@code null} when no valid trace context is active.
     *
     * @param tracer active Micrometer tracer, or null if tracing is disabled
     * @return W3C traceparent string or null
     */
    public static String resolveCurrentTraceparent(Tracer tracer) {
        if (tracer == null) {
            return null;
        }
        Span currentSpan = tracer.currentSpan();
        if (currentSpan == null || currentSpan.context() == null) {
            return null;
        }
        TraceContext context = currentSpan.context();
        String traceId = context.traceId();
        String spanId = context.spanId();
        if (traceId == null || traceId.length() != 32 || spanId == null || spanId.length() != 16) {
            return null;
        }
        String flags = Boolean.TRUE.equals(context.sampled()) ? "01" : "00";
        return "00-" + traceId + "-" + spanId + "-" + flags;
    }

    private static String extractSpanTraceId(ObjectProvider<Tracer> tracerProvider) {
        if (tracerProvider == null) {
            return null;
        }
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer == null) {
            return null;
        }
        Span currentSpan = tracer.currentSpan();
        if (currentSpan == null) {
            return null;
        }
        return currentSpan.context().traceId();
    }
}
