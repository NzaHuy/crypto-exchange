package com.cryptoexchange.auth.security;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

/**
 * Handles unauthenticated and rejected requests, serializing RFC 7807 problem details with HTTP 401
 * UNAUTHORIZED status and distributed tracing metadata.
 */
@Component
public class Http401AuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final Logger log =
            LoggerFactory.getLogger(Http401AuthenticationEntryPoint.class);

    private final ObjectMapper objectMapper;
    private final ObjectProvider<Tracer> tracerProvider;

    public Http401AuthenticationEntryPoint(
            ObjectMapper objectMapper, ObjectProvider<Tracer> tracerProvider) {
        this.objectMapper = (objectMapper != null) ? objectMapper.copy() : new ObjectMapper();
        this.tracerProvider = tracerProvider;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException)
            throws IOException {
        ErrorCode errorCode = resolveErrorCode(request);
        String message = resolveErrorMessage(request, errorCode, authException);
        String traceId = resolveTraceId(request);

        log.warn(
                "Authentication failure on request {} [code={}, traceId={}]: {}",
                request.getRequestURI(),
                errorCode,
                traceId,
                message);

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.UNAUTHORIZED.value(),
                        errorCode.name(),
                        message,
                        request.getRequestURI(),
                        traceId);

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private ErrorCode resolveErrorCode(HttpServletRequest request) {
        Object attrCode = request.getAttribute(SecurityConstants.AUTH_ERROR_CODE);
        if (attrCode instanceof ErrorCode ec) {
            return ec;
        }
        if (attrCode instanceof String codeStr) {
            try {
                return ErrorCode.valueOf(codeStr);
            } catch (IllegalArgumentException ignored) {
                // fallback to default
            }
        }
        return ErrorCode.UNAUTHORIZED;
    }

    private String resolveErrorMessage(
            HttpServletRequest request,
            ErrorCode errorCode,
            AuthenticationException authException) {
        Object attrMsg = request.getAttribute(SecurityConstants.AUTH_ERROR_MESSAGE);
        if (attrMsg instanceof String msg && !msg.isBlank()) {
            return msg;
        }
        if (errorCode == ErrorCode.TOKEN_EXPIRED) {
            return "Authentication token has expired";
        }
        if (errorCode == ErrorCode.TOKEN_INVALID) {
            return (authException != null && authException.getMessage() != null)
                    ? authException.getMessage()
                    : "Authentication token is invalid";
        }
        return errorCode.getDefaultMessage();
    }

    private String resolveTraceId(HttpServletRequest request) {
        String incomingTrace = request.getHeader(HeaderConstants.X_TRACE_ID);
        if (incomingTrace != null && !incomingTrace.isBlank()) {
            return incomingTrace.trim();
        }
        String spanTraceId = extractSpanTraceId();
        if (spanTraceId != null) {
            return spanTraceId;
        }
        String traceparent = request.getHeader(HeaderConstants.TRACEPARENT);
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    private String extractSpanTraceId() {
        Tracer tracer = tracerProvider.getIfAvailable();
        if (tracer == null) {
            return null;
        }
        io.micrometer.tracing.Span currentSpan = tracer.currentSpan();
        if (currentSpan == null) {
            return null;
        }
        return currentSpan.context().traceId();
    }
}
