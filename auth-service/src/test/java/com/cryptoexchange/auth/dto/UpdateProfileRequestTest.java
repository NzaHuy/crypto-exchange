package com.cryptoexchange.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.text.Normalizer;
import java.text.Normalizer.Form;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UpdateProfileRequestTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Alice",
                "Bob Trader",
                "trader_01",
                "crypto-king",
                "user.name",
                "Nguyễn Văn A",
                "Đỗ Trần Nam",
                "Lê Thị Thảo Trang",
                "Ab",
                "A",
                "李"
            })
    @DisplayName("Valid nicknames produce no validation violations")
    void validNickname_producesNoViolations(String nickname) {
        UpdateProfileRequest request = new UpdateProfileRequest(nickname);
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("Decomposed Unicode (NFD from macOS/iOS) is normalized to NFC and valid")
    void decomposedUnicodeNfd_isNormalizedToNfcAndValid() {
        String nfd = Normalizer.normalize("Nguyễn Văn A", Form.NFD);
        // Ensure the test fixture is actually in NFD form
        assertThat(Normalizer.isNormalized(nfd, Form.NFD)).isTrue();

        UpdateProfileRequest request = new UpdateProfileRequest(nfd);
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
        assertThat(request.nickname()).isEqualTo("Nguyễn Văn A");
        assertThat(Normalizer.isNormalized(request.nickname(), Form.NFC)).isTrue();
    }

    @Test
    @DisplayName(
            "Leading and trailing whitespace (including Unicode whitespace) is sanitized via compact constructor")
    void leadingAndTrailingWhitespace_isSanitizedAndValid() {
        UpdateProfileRequest request = new UpdateProfileRequest(" \u00A0 Alice Trader \u00A0 ");
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
        assertThat(request.nickname()).isEqualTo("Alice Trader");
    }

    @Test
    @DisplayName("Nickname exactly 100 valid characters is accepted")
    void nicknameExactly100Characters_isValid() {
        String nickname100 = "a".repeat(100);
        UpdateProfileRequest request = new UpdateProfileRequest(nickname100);
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\t", "\n"})
    @DisplayName("Null, empty or blank nickname produces validation violation")
    void nullOrBlankNickname_producesViolation(String nickname) {
        UpdateProfileRequest request = new UpdateProfileRequest(nickname);
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("nickname"));
    }

    @Test
    @DisplayName("Nickname exceeding 100 characters produces validation violation")
    void nicknameExceeding100Characters_producesViolation() {
        UpdateProfileRequest request = new UpdateProfileRequest("a".repeat(101));
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("nickname"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Alice  Bob", // consecutive whitespace
                "<script>alert(1)</script>", // XSS html tag
                "Trader<Crypto>", // html brackets
                "Alice\nBob", // newline
                "Alice\rBob", // carriage return
                "Alice\tBob", // tab
                "Trader 🚀", // emoji disallowed
                "Bad@Char", // invalid special char
                "Alice#1", // hash sign
                "Alice$King" // dollar sign
            })
    @DisplayName("Nicknames with invalid characters or formatting produce violations")
    void invalidNicknameCharactersOrFormatting_producesViolation(String nickname) {
        UpdateProfileRequest request = new UpdateProfileRequest(nickname);
        Set<ConstraintViolation<UpdateProfileRequest>> violations = validator.validate(request);
        assertThat(violations)
                .isNotEmpty()
                .anyMatch(v -> v.getPropertyPath().toString().equals("nickname"));
    }
}
