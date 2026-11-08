package com.cryptoexchange.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class LogoutRequestTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @Test
    @DisplayName("Valid refresh token produces no validation violations")
    void validRefreshToken_producesNoViolations() {
        LogoutRequest request = new LogoutRequest("sample-valid-refresh-token-1234567890");
        Set<ConstraintViolation<LogoutRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
        assertThat(request.refreshToken()).isEqualTo("sample-valid-refresh-token-1234567890");
    }

    @Test
    @DisplayName("Compact constructor trims leading and trailing whitespace")
    void whitespace_isTrimmedByConstructor() {
        LogoutRequest request = new LogoutRequest("   trimmed-token-value   ");
        assertThat(request.refreshToken()).isEqualTo("trimmed-token-value");
        Set<ConstraintViolation<LogoutRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\t", "\n"})
    @DisplayName("Null, empty, or blank refresh token produces validation violation")
    void blankRefreshToken_producesViolation(String token) {
        LogoutRequest request = new LogoutRequest(token);
        Set<ConstraintViolation<LogoutRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("refreshToken"));
    }

    @Test
    @DisplayName("Refresh token exceeding 255 characters produces validation violation")
    void refreshTokenExceeding255Chars_producesViolation() {
        String longToken = "a".repeat(256);
        LogoutRequest request = new LogoutRequest(longToken);
        Set<ConstraintViolation<LogoutRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("refreshToken"));
    }

    @Test
    @DisplayName("Refresh token of exactly 255 characters is valid")
    void refreshTokenExactly255Chars_isValid() {
        String exactToken = "b".repeat(255);
        LogoutRequest request = new LogoutRequest(exactToken);
        Set<ConstraintViolation<LogoutRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("toString() masks token credentials to prevent log leaks")
    void toString_masksCredentials() {
        LogoutRequest request = new LogoutRequest("super-secret-refresh-token-value");
        assertThat(request.toString()).isEqualTo("LogoutRequest[refreshToken=[PROTECTED]]");
        assertThat(request.toString()).doesNotContain("super-secret-refresh-token-value");
    }
}
