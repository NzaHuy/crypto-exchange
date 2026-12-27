package com.cryptoexchange.wallet.security;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.util.TraceIdUtils;
import io.micrometer.tracing.Span;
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
