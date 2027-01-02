package com.cryptoexchange.openapi.customizer;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springdoc.api.OpenApiResourceNotFoundException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Ensures missing OpenAPI groups (for example, {@code /v3/api-docs/internal} on services without
 * internal specs) always resolve to HTTP 404 even when a service defines a catch-all
 * {@code @RestControllerAdvice} handling {@link Exception}.
 */
@Hidden
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OpenApiResourceNotFoundAdvice {

    @ExceptionHandler(OpenApiResourceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleOpenApiResourceNotFound(
            OpenApiResourceNotFoundException ex, HttpServletRequest request) {
        String path = request != null ? request.getRequestURI() : null;
        ApiErrorResponse body =
                ApiErrorResponse.of(
                        HttpStatus.NOT_FOUND.value(),
                        ErrorCode.RESOURCE_NOT_FOUND.name(),
                        ErrorCode.RESOURCE_NOT_FOUND.getDefaultMessage(),
                        path,
                        null,
                        List.of());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }
}
