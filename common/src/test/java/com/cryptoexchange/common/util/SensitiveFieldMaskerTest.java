package com.cryptoexchange.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class SensitiveFieldMaskerTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "password",
                "currentPassword",
                "client_secret",
                "refreshToken",
                "totpCode",
                "backupCode",
                "backup_code",
                "apiKey",
                "api-key",
                "credential"
            })
    void masksSensitiveFieldsCaseInsensitively(String fieldName) {
        assertThat(SensitiveFieldMasker.isSensitiveField(fieldName)).isTrue();
        assertThat(SensitiveFieldMasker.maskIfSensitive(fieldName, "super-secret-value"))
                .isEqualTo(SensitiveFieldMasker.MASK);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "email", "username", "symbol", "price", "quantity"})
    void leavesNonSensitiveFieldsUnchangedAndPreservesNull(String fieldName) {
        assertThat(SensitiveFieldMasker.isSensitiveField(fieldName)).isFalse();
        assertThat(SensitiveFieldMasker.maskIfSensitive(fieldName, "abc")).isEqualTo("abc");
        assertThat(SensitiveFieldMasker.maskIfSensitive(fieldName, null)).isNull();
    }

    @Test
    void masksEvenWhenRejectedValueIsNull() {
        assertThat(SensitiveFieldMasker.maskIfSensitive("password", null))
                .isEqualTo(SensitiveFieldMasker.MASK);
    }
}
