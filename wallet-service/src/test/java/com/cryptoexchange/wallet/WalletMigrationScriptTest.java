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
                    .contains("CONSTRAINT fk_ledger_entries_balance FOREIGN KEY")
                    .contains("CREATE OR REPLACE FUNCTION prevent_ledger_entry_mutation()")
                    .contains("CREATE TRIGGER trg_ledger_entries_immutable")
                    .contains("BEFORE UPDATE OR DELETE ON ledger_entries")
                    .contains("CREATE TRIGGER trg_ledger_entries_immutable_truncate")
                    .contains("BEFORE TRUNCATE ON ledger_entries")
                    .contains("WHERE status = 'PENDING'");
        }
    }

    @Test
    @DisplayName("V3__transactions_user_pagination_index.sql exists and contains expected index")
    void shouldContainExpectedV3Migration() throws Exception {
        try (InputStream stream =
                getClass()
                        .getResourceAsStream(
                                "/db/migration/V3__transactions_user_pagination_index.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE INDEX idx_transactions_user_pagination")
                    .contains("transactions(user_id, created_at DESC, id DESC)");
        }
    }

    @Test
    @DisplayName(
            "V4__transactions_idempotency_key.sql exists and contains expected column and index")
    void shouldContainExpectedV4Migration() throws Exception {
        try (InputStream stream =
                getClass()
                        .getResourceAsStream(
                                "/db/migration/V4__transactions_idempotency_key.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("ALTER TABLE transactions ADD COLUMN idempotency_key VARCHAR(255)")
                    .contains("CREATE UNIQUE INDEX uq_transactions_user_idempotency_key")
                    .contains("ON transactions(user_id, idempotency_key)");
        }
    }

    @Test
    @DisplayName(
            "V5__ledger_hold_place_idempotency.sql exists and contains expected partial unique index")
    void shouldContainExpectedV5Migration() throws Exception {
        try (InputStream stream =
                getClass()
                        .getResourceAsStream(
                                "/db/migration/V5__ledger_hold_place_idempotency.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE UNIQUE INDEX uq_ledger_entries_hold_place_order")
                    .contains("ON ledger_entries(source_type, source_id)")
                    .contains("WHERE entry_type = 'HOLD_PLACE' AND source_type = 'ORDER'");
        }
    }

    @Test
    @DisplayName(
            "V6__ledger_hold_release_idempotency.sql exists and contains expected partial unique index")
    void shouldContainExpectedV6Migration() throws Exception {
        try (InputStream stream =
                getClass()
                        .getResourceAsStream(
                                "/db/migration/V6__ledger_hold_release_idempotency.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE UNIQUE INDEX uq_ledger_entries_hold_release_order")
                    .contains("ON ledger_entries(source_type, source_id)")
                    .contains("WHERE entry_type = 'HOLD_RELEASE' AND source_type = 'ORDER'");
        }
    }
}
