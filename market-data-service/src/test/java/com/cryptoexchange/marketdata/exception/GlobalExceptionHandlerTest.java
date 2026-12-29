package com.cryptoexchange.marketdata.exception;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        ObjectProvider<Tracer> tracerProvider = mock(ObjectProvider.class);
        when(tracerProvider.getIfAvailable()).thenReturn(null);
        handler = new GlobalExceptionHandler(tracerProvider);
    }

    @SuppressWarnings("unchecked")
    @Test
    void handlesStandardErrorsAndSanitizesTraceId() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/klines");
        req.addHeader(HeaderConstants.X_TRACE_ID, "unsafe\r\nheader");

        assertStatus(
                handler.handleUnreadableMessage(
                        new HttpMessageNotReadableException(
                                "bad", new MockHttpInputMessage(new byte[0])),
                        req),
                HttpStatus.BAD_REQUEST,
                ErrorCode.INVALID_INPUT);
        assertStatus(
                handler.handleNotFound(
                        new NoResourceFoundException(HttpMethod.GET, "/missing"), req),
                HttpStatus.NOT_FOUND,
                ErrorCode.RESOURCE_NOT_FOUND);
        assertStatus(
                handler.handleMethodNotSupported(
                        new HttpRequestMethodNotSupportedException("POST"), req),
                HttpStatus.METHOD_NOT_ALLOWED,
                ErrorCode.METHOD_NOT_ALLOWED);
        assertStatus(
                handler.handleMediaTypeNotSupported(
                        new HttpMediaTypeNotSupportedException("text/plain"), req),
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                ErrorCode.UNSUPPORTED_MEDIA_TYPE);

        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("getKlines.limit");
        when(violation.getPropertyPath()).thenReturn(path);
        when(violation.getInvalidValue()).thenReturn(9999);
        when(violation.getMessage()).thenReturn("must be <= 1000");
        ResponseEntity<ApiErrorResponse> constraintResponse =
                handler.handleConstraintViolation(
                        new ConstraintViolationException(Set.of(violation)), req);
        assertThat(constraintResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(Objects.requireNonNull(constraintResponse.getBody()).errors().getFirst().field())
                .isEqualTo("limit");
        assertThat(constraintResponse.getBody().traceId()).matches("^[a-zA-Z0-9_-]{1,64}$");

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
        assertThat(body.traceId()).matches("^[a-zA-Z0-9_-]{1,64}$");
    }
}
