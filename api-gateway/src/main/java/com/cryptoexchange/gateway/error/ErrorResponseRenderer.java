package com.cryptoexchange.gateway.error;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.util.TraceIdUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Deep module responsible for rendering standardized RFC 7807 ApiErrorResponse payloads to reactive
 * ServerHttpResponse.
 */
@Component
public class ErrorResponseRenderer {

    private static final Logger log = LoggerFactory.getLogger(ErrorResponseRenderer.class);

    private static final byte[] FALLBACK_ERROR_BYTES =
            ("{\"status\":500,\"code\":\"INTERNAL_SERVER_ERROR\",\"message\":\"An unexpected error"
                            + " occurred\",\"timestamp\":0,\"path\":\"\",\"traceId\":\"\",\"errors\":[]}")
                    .getBytes(StandardCharsets.UTF_8);

    private final ObjectMapper objectMapper;

    public ErrorResponseRenderer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy();
    }

    /**
     * Renders an RFC 7807 ApiErrorResponse with the given status, error code, and message.
     *
     * @param exchange the reactive server web exchange
     * @param httpStatus the HTTP status code to return
     * @param errorCode the domain error code
     * @param message the human-readable error description
     * @return completion Mono
     */
    public Mono<Void> render(
            ServerWebExchange exchange,
            HttpStatusCode httpStatus,
            ErrorCode errorCode,
            String message) {
        return render(exchange, httpStatus, errorCode, message, resolveTraceId(exchange));
    }

    /**
     * Renders an RFC 7807 ApiErrorResponse with the given status, error code, message, and traceId.
     *
     * @param exchange the reactive server web exchange
     * @param httpStatus the HTTP status code to return
     * @param errorCode the domain error code
     * @param message the human-readable error description
     * @param traceId the distributed trace correlation identifier
     * @return completion Mono
     */
    public Mono<Void> render(
            ServerWebExchange exchange,
            HttpStatusCode httpStatus,
            ErrorCode errorCode,
            String message,
            String traceId) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.empty();
        }

        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(httpStatus);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        String path = exchange.getRequest().getPath().value();
        String effectiveTraceId =
                (traceId != null && !traceId.isBlank()) ? traceId : resolveTraceId(exchange);

        if (!response.getHeaders().containsKey(HeaderConstants.X_TRACE_ID)
                && !effectiveTraceId.isBlank()) {
            response.getHeaders().set(HeaderConstants.X_TRACE_ID, effectiveTraceId);
        }

        String msg =
                (message != null && !message.isBlank()) ? message : errorCode.getDefaultMessage();
        ApiErrorResponse errorResponse =
                ApiErrorResponse.of(
                        httpStatus.value(), errorCode.name(), msg, path, effectiveTraceId);

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(errorResponse);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize ApiErrorResponse", e);
            bytes = FALLBACK_ERROR_BYTES;
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    /**
     * Resolves the trace identifier for the exchange, checking request headers, response headers,
     * or falling back to the request ID.
     *
     * @param exchange the reactive server web exchange
     * @return non-null trace identifier
     */
    public String resolveTraceId(ServerWebExchange exchange) {
        String sanitized =
                TraceIdUtils.sanitize(
                        exchange.getRequest().getHeaders().getFirst(HeaderConstants.X_TRACE_ID));
        if (sanitized != null) {
            return sanitized;
        }
        sanitized =
                TraceIdUtils.sanitize(
                        exchange.getResponse().getHeaders().getFirst(HeaderConstants.X_TRACE_ID));
        if (sanitized != null) {
            return sanitized;
        }
        String traceparent =
                TraceIdUtils.extractFromTraceparent(
                        exchange.getRequest().getHeaders().getFirst(HeaderConstants.TRACEPARENT));
        if (traceparent != null) {
            return traceparent;
        }
        return exchange.getRequest().getId();
    }
}
