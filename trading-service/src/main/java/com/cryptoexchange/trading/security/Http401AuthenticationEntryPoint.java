package com.cryptoexchange.trading.security;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
        String message = errorCode.getDefaultMessage();
        String traceId = TraceIdResolver.resolveTraceId(request, tracerProvider);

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
        return ErrorCode.UNAUTHORIZED;
    }
}
