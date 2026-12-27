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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

/**
 * Handles authorization failures, serializing standardized problem details with HTTP 403 FORBIDDEN
 * status and distributed tracing metadata.
 */
@Component
public class Http403AccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(Http403AccessDeniedHandler.class);

    private final ObjectMapper objectMapper;
    private final ObjectProvider<Tracer> tracerProvider;

    public Http403AccessDeniedHandler(
            ObjectMapper objectMapper, ObjectProvider<Tracer> tracerProvider) {
        this.objectMapper = (objectMapper != null) ? objectMapper.copy() : new ObjectMapper();
        this.tracerProvider = tracerProvider;
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException)
            throws IOException {
        ErrorCode errorCode = ErrorCode.FORBIDDEN;
        String message = errorCode.getDefaultMessage();
        String traceId = TraceIdResolver.resolveTraceId(request, tracerProvider);

        log.warn(
                "Authorization failure on request {} [code={}, traceId={}]: {}",
                request.getRequestURI(),
                errorCode,
                traceId,
                message);

        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.FORBIDDEN.value(),
                        errorCode.name(),
                        message,
                        request.getRequestURI(),
                        traceId);

        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
