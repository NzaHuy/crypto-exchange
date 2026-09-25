package com.cryptoexchange.gateway.error;

import com.cryptoexchange.common.enums.ErrorCode;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
@Component
@Order(-2)
@RequiredArgsConstructor
public class GlobalErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    private final ErrorResponseRenderer errorResponseRenderer;

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        HttpStatusCode status = determineHttpStatus(ex);
        ErrorCode errorCode = determineErrorCode(status, ex);
        String message = determineMessage(status, errorCode, ex);

        log.error(
                "Gateway error occurred: status={}, code={}, path={}, exception={}",
                status.value(),
                errorCode.name(),
                exchange.getRequest().getPath().value(),
                ex.getMessage());

        return errorResponseRenderer.render(exchange, status, errorCode, message);
    }

    private HttpStatusCode determineHttpStatus(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            return rse.getStatusCode();
        }
        if (ex instanceof TimeoutException
                || (ex.getCause() != null && ex.getCause() instanceof TimeoutException)) {
            return HttpStatus.GATEWAY_TIMEOUT;
        }
        if (ex instanceof ConnectException
                || (ex.getCause() != null && ex.getCause() instanceof ConnectException)) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }

    private ErrorCode determineErrorCode(HttpStatusCode status, Throwable ex) {
        return switch (status.value()) {
            case 404 -> ErrorCode.RESOURCE_NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 401 -> ErrorCode.UNAUTHORIZED;
            case 403 -> ErrorCode.FORBIDDEN;
            case 429 -> ErrorCode.RATE_LIMIT_EXCEEDED;
            case 502, 503, 504 -> ErrorCode.SERVICE_UNAVAILABLE;
            default -> ErrorCode.INTERNAL_SERVER_ERROR;
        };
    }

    private String determineMessage(HttpStatusCode status, ErrorCode errorCode, Throwable ex) {
        if (status.value() == 404) {
            return "Requested route or resource not found";
        }
        if (status.value() == 504) {
            return "Downstream service timed out";
        }
        if (status.value() == 502 || status.value() == 503) {
            return "Downstream service is temporarily unavailable";
        }
        if (ex instanceof ResponseStatusException rse && rse.getReason() != null) {
            return rse.getReason();
        }
        return errorCode.getDefaultMessage();
    }
}
