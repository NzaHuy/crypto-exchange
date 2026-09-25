package com.cryptoexchange.gateway.filter;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Defense-in-depth WebFilter blocking any requests targeting internal endpoints at the API Gateway
 * before route matching or handler mapping occurs.
 */
@Slf4j
@Component
public class InternalEndpointBlockFilter implements WebFilter, Ordered {

    private static final String INTERNAL_PATH_PREFIX = "/internal";
    private static final String INTERNAL_PATH_SEGMENT = "/internal/";
    private static final Pattern MATRIX_PARAM_PATTERN = Pattern.compile(";[^/]*");

    private static final byte[] FALLBACK_FORBIDDEN_BYTES =
            ("{\"status\":403,\"code\":\"FORBIDDEN\",\"message\":\"Access to internal endpoints is"
                            + " blocked at API Gateway\",\"timestamp\":0,\"path\":\"\",\"traceId\":\"\",\"errors\":[]}")
                    .getBytes(StandardCharsets.UTF_8);

    private final ObjectMapper objectMapper;

    public InternalEndpointBlockFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper.copy();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String normalizedPath = exchange.getRequest().getPath().value();
        String rawPath = exchange.getRequest().getURI().getRawPath();

        if (isInternalPath(normalizedPath) || isInternalPath(rawPath)) {
            log.warn(
                    "Blocked request to internal endpoint. Path: {}, Client: {}",
                    normalizedPath,
                    exchange.getRequest().getRemoteAddress());
            return blockInternalAccess(exchange, normalizedPath);
        }

        return chain.filter(exchange);
    }

    private boolean isInternalPath(String path) {
        if (path == null) {
            return false;
        }
        String sanitized = sanitizePath(path);
        return sanitized.equals(INTERNAL_PATH_PREFIX)
                || sanitized.startsWith(INTERNAL_PATH_SEGMENT)
                || sanitized.contains(INTERNAL_PATH_SEGMENT)
                || sanitized.endsWith(INTERNAL_PATH_PREFIX);
    }

    private String sanitizePath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return MATRIX_PARAM_PATTERN.matcher(lower).replaceAll("");
    }

    private Mono<Void> blockInternalAccess(ServerWebExchange exchange, String path) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.FORBIDDEN);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        String traceId = exchange.getRequest().getHeaders().getFirst(HeaderConstants.X_TRACE_ID);
        if (traceId == null || traceId.isBlank()) {
            traceId = exchange.getRequest().getId();
        }

        ApiErrorResponse errorResponse =
                ApiErrorResponse.of(
                        ErrorCode.FORBIDDEN,
                        "Access to internal endpoints is blocked at API Gateway",
                        path,
                        traceId);

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(errorResponse);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize ApiErrorResponse", e);
            bytes = FALLBACK_FORBIDDEN_BYTES;
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
