package com.cryptoexchange.trading.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiErrorResponse;
import io.micrometer.tracing.Tracer;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

class GlobalExceptionHandlerStandardizationTest {

    private GlobalExceptionHandler handler;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        ObjectProvider<Tracer> tracerProvider = mock(ObjectProvider.class);
        when(tracerProvider.getIfAvailable()).thenReturn(null);
        handler = new GlobalExceptionHandler(tracerProvider);
    }

    @Test
    void mapsStandardHttpErrorsConsistently() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/orders");
        assertStatus(
                handler.handleMissingParameter(
                        new MissingServletRequestParameterException("symbol", "String"), req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleIllegalArgument(new IllegalArgumentException("bad"), req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleAccessDenied(new AccessDeniedException("denied"), req),
                HttpStatus.FORBIDDEN,
                ErrorCode.FORBIDDEN);
        assertStatus(
                handler.handleNotFound(
                        new NoResourceFoundException(HttpMethod.GET, "/missing"), req),
                HttpStatus.NOT_FOUND,
                ErrorCode.RESOURCE_NOT_FOUND);
        assertStatus(
                handler.handleMethodNotSupported(
                        new HttpRequestMethodNotSupportedException("PATCH"), req),
                HttpStatus.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED);
        assertStatus(
                handler.handleMediaTypeNotSupported(
                        new HttpMediaTypeNotSupportedException("text/plain"), req),
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    @SuppressWarnings("unchecked")
    @Test
    void handlesConstraintViolationAndDataIntegrityBySqlState() {
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("placeOrder.apiKey");
        when(violation.getPropertyPath()).thenReturn(path);
        when(violation.getInvalidValue()).thenReturn("key-123");
        when(violation.getMessage()).thenReturn("invalid");

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/orders");
        ResponseEntity<ApiErrorResponse> constraintResponse =
                handler.handleConstraintViolation(
                        new ConstraintViolationException(Set.of(violation)), req);
        assertThat(constraintResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(
                        Objects.requireNonNull(constraintResponse.getBody())
                                .errors()
                                .getFirst()
                                .rejectedValue())
                .isEqualTo("[PROTECTED]");

        assertStatus(
                handler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException(
                                "dup", new SQLException("duplicate key", "23505")),
                        req),
                HttpStatus.CONFLICT,
                ErrorCode.DUPLICATE_RESOURCE);
        assertStatus(
                handler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException(
                                "not null", new SQLException("not null", "23502")),
                        req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException(
                                "other", new SQLException("other", "99999")),
                        req),
                HttpStatus.INTERNAL_SERVER_ERROR,
                ErrorCode.INTERNAL_SERVER_ERROR);
    }

    private static void assertStatus(
            ResponseEntity<ApiErrorResponse> response, HttpStatus status, ErrorCode code) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.status()).isEqualTo(status.value());
        assertThat(body.code()).isEqualTo(code.name());
    }
}
