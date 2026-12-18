package com.cryptoexchange.trading.security;

import com.cryptoexchange.common.constant.HeaderConstants;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;

/** Utility for extracting or generating distributed trace identifiers across HTTP boundaries. */
public final class TraceIdResolver {

    private static final Pattern SAFE_TRACE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private TraceIdResolver() {}

    /**
     * Resolves the distributed trace ID for an incoming HTTP request.
     *
     * <p>Resolution precedence:
     *
     * <ol>
     *   <li>X-Trace-Id header (if alphanumeric and within length limits)
     *   <li>Active Micrometer Tracer current span context
     *   <li>W3C traceparent header (extracting the 32-hex trace ID)
     *   <li>Random UUID fallback (without hyphens)
     * </ol>
     *
     * @param request current HTTP request
     * @param tracerProvider provider for distributed tracer
     * @return safe non-blank trace ID string
     */
    public static String resolveTraceId(
            HttpServletRequest request, ObjectProvider<Tracer> tracerProvider) {
        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            String trimmed = incomingTrace.trim();
            if (SAFE_TRACE_ID_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        if (tracerProvider != null) {
            Tracer tracer = tracerProvider.getIfAvailable();
            if (tracer != null) {
                Span currentSpan = tracer.currentSpan();
                if (currentSpan != null) {
                    return currentSpan.context().traceId();
                }
            }
        }
        String traceparent = request.getHeader(HeaderConstants.TRACEPARENT);
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        return UUID.randomUUID().toString().replace("-", "");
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
}
