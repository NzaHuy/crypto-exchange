package com.cryptoexchange.auth.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BackupCodeGeneratorTest {

    @Test
    @DisplayName("Generates requested number of backup codes formatted as XXXX-XXXX")
    void generateCodes_returnsRequestedCountAndFormat() {
        List<String> codes = BackupCodeGenerator.generateCodes(10);

        assertThat(codes).hasSize(10);
        for (String code : codes) {
            assertThat(code)
                    .matches(
                            "^[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{4}-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{4}$");
        }
    }

    @Test
    @DisplayName("Generated codes contain only unambiguous characters")
    void generateCodes_containsOnlyUnambiguousCharacters() {
        List<String> codes = BackupCodeGenerator.generateCodes(50);

        for (String code : codes) {
            String raw = code.replace("-", "");
            assertThat(raw).doesNotContain("0", "O", "1", "I", "l");
            for (char c : raw.toCharArray()) {
                assertThat(BackupCodeGenerator.ALPHABET).contains(String.valueOf(c));
            }
        }
    }

    @Test
    @DisplayName("Generates unique codes across batch")
    void generateCodes_generatesUniqueCodes() {
        List<String> codes = BackupCodeGenerator.generateCodes(100);
        Set<String> uniqueCodes = new HashSet<>(codes);

        assertThat(uniqueCodes).hasSize(100);
    }

    @Test
    @DisplayName("Returns empty list for non-positive count")
    void generateCodes_returnsEmptyForNonPositiveCount() {
        assertThat(BackupCodeGenerator.generateCodes(0)).isEmpty();
        assertThat(BackupCodeGenerator.generateCodes(-5)).isEmpty();
    }
}
