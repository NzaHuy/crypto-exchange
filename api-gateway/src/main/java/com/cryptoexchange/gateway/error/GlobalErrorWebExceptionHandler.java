package com.cryptoexchange.gateway.error;

import com.cryptoexchange.common.enums.ErrorCode;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Global reactive exception handler mapping all Gateway exceptions to RFC 7807 ApiErrorResponse.
 * Registered with Order(-2) to take precedence over Spring Boot's DefaultErrorWebExceptionHandler
 * (-1).
 */
@Component
@Order(-2)
public class GlobalErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalErrorWebExceptionHandler.class);

    private final ErrorResponseRenderer errorResponseRenderer;

    public GlobalErrorWebExceptionHandler(ErrorResponseRenderer errorResponseRenderer) {
        this.errorResponseRenderer = errorResponseRenderer;
    }

    private record ErrorMapping(
            HttpStatusCode status, ErrorCode errorCode, String defaultMessage) {}

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        ErrorMapping mapping = mapException(ex);
        String message = resolveMessage(mapping, ex);
        String traceId = errorResponseRenderer.resolveTraceId(exchange);

        log.error(
                "Gateway error occurred: status={}, code={}, path={}, traceId={}, message={}",
                mapping.status().value(),
                mapping.errorCode().name(),
                exchange.getRequest().getPath().value(),
                traceId,
                ex.getMessage());

        return errorResponseRenderer.render(
                exchange, mapping.status(), mapping.errorCode(), message, traceId);
    }

    private ErrorMapping mapException(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            HttpStatusCode status = rse.getStatusCode();
            return switch (status.value()) {
                case 400 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.INVALID_INPUT,
                                ErrorCode.INVALID_INPUT.getDefaultMessage());
                case 404 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.RESOURCE_NOT_FOUND,
                                "Requested route or resource not found");
                case 405 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.METHOD_NOT_ALLOWED,
                                ErrorCode.METHOD_NOT_ALLOWED.getDefaultMessage());
                case 409 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.DUPLICATE_RESOURCE,
                                ErrorCode.DUPLICATE_RESOURCE.getDefaultMessage());
                case 415 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                                ErrorCode.UNSUPPORTED_MEDIA_TYPE.getDefaultMessage());
                case 401 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.UNAUTHORIZED,
                                ErrorCode.UNAUTHORIZED.getDefaultMessage());
                case 403 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.FORBIDDEN,
                                ErrorCode.FORBIDDEN.getDefaultMessage());
                case 429 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.RATE_LIMIT_EXCEEDED,
                                ErrorCode.RATE_LIMIT_EXCEEDED.getDefaultMessage());
                case 502, 503 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.SERVICE_UNAVAILABLE,
                                "Downstream service is temporarily unavailable");
                case 504 ->
                        new ErrorMapping(
                                status,
                                ErrorCode.SERVICE_UNAVAILABLE,
                                "Downstream service timed out");
                default ->
                        new ErrorMapping(
                                status,
                                ErrorCode.INTERNAL_SERVER_ERROR,
                                ErrorCode.INTERNAL_SERVER_ERROR.getDefaultMessage());
            };
        }
        if (hasCause(ex, TimeoutException.class)) {
            return new ErrorMapping(
                    HttpStatus.GATEWAY_TIMEOUT,
                    ErrorCode.SERVICE_UNAVAILABLE,
                    "Downstream service timed out");
        }
        if (hasCause(ex, ConnectException.class)) {
            return new ErrorMapping(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCode.SERVICE_UNAVAILABLE,
                    "Downstream service is temporarily unavailable");
        }
        return new ErrorMapping(
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR.getDefaultMessage());
    }

    private String resolveMessage(ErrorMapping mapping, Throwable ex) {
        if (ex instanceof ResponseStatusException rse && !mapping.status().is5xxServerError()) {
            String reason = rse.getReason();
            if (reason != null && !reason.isBlank()) {
                return reason;
            }
        }
        return mapping.defaultMessage();
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> expectedType) {
        Throwable current = ex;
        int depth = 0;
        while (current != null && depth < 10) {
            if (expectedType.isInstance(current)) {
                return true;
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }
}
