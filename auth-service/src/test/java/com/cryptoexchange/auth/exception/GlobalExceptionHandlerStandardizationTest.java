package com.cryptoexchange.auth.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.constant.HeaderConstants;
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
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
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
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/test");
        req.addHeader(HeaderConstants.X_TRACE_ID, "bad\ninjection");

        assertStatus(
                handler.handleMissingParameter(
                        new MissingServletRequestParameterException("code", "String"), req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleTypeMismatch(
                        new MethodArgumentTypeMismatchException(
                                "x",
                                Integer.class,
                                "limit",
                                mock(MethodParameter.class),
                                new IllegalArgumentException("bad")),
                        req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleIllegalArgument(new IllegalArgumentException("bad arg"), req),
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
                        new HttpRequestMethodNotSupportedException("DELETE"), req),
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
    void masksSensitiveConstraintViolations() {
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("verify.backup_code");
        when(violation.getPropertyPath()).thenReturn(path);
        when(violation.getInvalidValue()).thenReturn("ABCD1234");
        when(violation.getMessage()).thenReturn("invalid code");

        ResponseEntity<ApiErrorResponse> response =
                handler.handleConstraintViolation(
                        new ConstraintViolationException(Set.of(violation)),
                        new MockHttpServletRequest("POST", "/2fa/verify"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiErrorResponse body = Objects.requireNonNull(response.getBody());
        assertThat(body.errors()).hasSize(1);
        assertThat(body.errors().getFirst().field()).isEqualTo("backup_code");
        assertThat(body.errors().getFirst().rejectedValue()).isEqualTo("[PROTECTED]");
    }

    @Test
    void mapsDataIntegrityViolationBySqlState() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/register");
        assertStatus(
                handler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException(
                                "dup", new SQLException("duplicate key on other_table", "23505")),
                        req),
                HttpStatus.CONFLICT,
                ErrorCode.DUPLICATE_RESOURCE);
        assertStatus(
                handler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException(
                                "check", new SQLException("check failed", "23514")),
                        req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleDataIntegrityViolation(
                        new DataIntegrityViolationException(
                                "other", new SQLException("unknown", "99999")),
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
        assertThat(body.traceId()).matches("^[a-zA-Z0-9_-]{1,64}$");
    }
}
