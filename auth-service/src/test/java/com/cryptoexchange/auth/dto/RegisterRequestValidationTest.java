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
import org.junit.jupiter.params.provider.ValueSource;

class RegisterRequestValidationTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @Test
    @DisplayName("Valid registration request produces no validation violations")
    void validRequest_producesNoViolations() {
        RegisterRequest request =
                new RegisterRequest("trader@crypto.local", "trader_01", "SecurePass123");
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid-email", "trader@", "@crypto.local", "   "})
    @DisplayName("Invalid email formats produce validation violations")
    void invalidEmail_producesViolation(String email) {
        RegisterRequest request = new RegisterRequest(email, "trader_01", "SecurePass123");
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("email"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "user name", "user@name", "user-name", "user!name"})
    @DisplayName("Invalid username formats produce validation violations")
    void invalidUsername_producesViolation(String username) {
        RegisterRequest request =
                new RegisterRequest("trader@crypto.local", username, "SecurePass123");
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("username"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Short1", // < 8 characters
                "alllowercase123", // Missing uppercase
                "ALLUPPERCASE123", // Missing lowercase
                "NoDigitsAtAllPassword", // Missing digit
            })
    @DisplayName("Weak passwords produce validation violations")
    void weakPassword_producesViolation(String password) {
        RegisterRequest request = new RegisterRequest("trader@crypto.local", "trader_01", password);
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("password"));
    }

    @Test
    @DisplayName("Password exceeding 72 characters produces violation to prevent BCrypt truncation")
    void passwordExceeding72Characters_producesViolation() {
        // 73 chars: "Aa1" + 70 'x's
        String longPassword = "Aa1" + "x".repeat(70);
        assertThat(longPassword).hasSize(73);

        RegisterRequest request =
                new RegisterRequest("trader@crypto.local", "trader_01", longPassword);
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("password"));
    }

    @Test
    @DisplayName("Password exactly 72 characters is valid")
    void password72Characters_isValid() {
        // 72 chars: "Aa1" + 69 'x's
        String maxPassword = "Aa1" + "x".repeat(69);
        assertThat(maxPassword).hasSize(72);

        RegisterRequest request =
                new RegisterRequest("trader@crypto.local", "trader_01", maxPassword);
        Set<ConstraintViolation<RegisterRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }
}
