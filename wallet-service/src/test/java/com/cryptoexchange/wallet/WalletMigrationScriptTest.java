package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WalletMigrationScriptTest {

    @Test
    @DisplayName("V1__init.sql exists and contains expected DDL for wallet_db")
    void shouldContainExpectedWalletDdl() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/db/migration/V1__init.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE TABLE balances")
                    .contains("CREATE TABLE ledger_entries")
                    .contains("CREATE TABLE transactions")
                    .contains("CREATE TABLE processed_events")
                    .contains("CREATE TABLE outbox_events")
                    .contains("UUID PRIMARY KEY NOT NULL")
                    .contains("NUMERIC(32,8)")
                    .contains("CHECK (available >= 0)")
                    .contains("CHECK (locked >= 0)")
                    .contains("WHERE status = 'PENDING'");
        }
    }
}
