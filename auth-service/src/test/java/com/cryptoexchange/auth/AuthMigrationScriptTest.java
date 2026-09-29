package com.cryptoexchange.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuthMigrationScriptTest {

    @Test
    @DisplayName("V1__init.sql exists and contains expected DDL for auth_db")
    void shouldContainExpectedAuthDdl() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/db/migration/V1__init.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE TABLE users")
                    .contains("CREATE TABLE two_factor_secrets")
                    .contains("CREATE TABLE backup_codes")
                    .contains("CREATE TABLE refresh_tokens")
                    .contains("UUID PRIMARY KEY NOT NULL")
                    .contains("CHECK (role IN ('ROLE_USER', 'ROLE_ADMIN'))")
                    .contains("WHERE revoked = FALSE");
        }
    }

    @Test
    @DisplayName("V2__case_insensitive_username.sql exists and creates lower username unique index")
    void shouldContainCaseInsensitiveUsernameIndex() throws Exception {
        try (InputStream stream =
                getClass().getResourceAsStream("/db/migration/V2__case_insensitive_username.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains(
                            "CREATE UNIQUE INDEX idx_users_username_lower ON users (LOWER(username));");
        }
    }
}
