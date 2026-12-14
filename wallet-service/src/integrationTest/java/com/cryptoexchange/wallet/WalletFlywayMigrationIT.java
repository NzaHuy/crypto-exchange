package com.cryptoexchange.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WalletFlywayMigrationIT extends AbstractWalletIT {

    @Autowired private Flyway flyway;

    @Test
    @DisplayName("Flyway applies V1, V2, and V3 migrations successfully on wallet_db")
    void shouldApplyMigrationsSuccessfully() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSizeGreaterThanOrEqualTo(3);
        assertThat(applied[0].getVersion().getVersion()).isEqualTo("1");
        assertThat(applied[0].getDescription()).isEqualTo("init");
        assertThat(applied[0].getState().isApplied()).isTrue();
        assertThat(applied[1].getVersion().getVersion()).isEqualTo("2");
        assertThat(applied[1].getDescription()).isEqualTo("transactions tx hash unique");
        assertThat(applied[1].getState().isApplied()).isTrue();
        assertThat(applied[2].getVersion().getVersion()).isEqualTo("3");
        assertThat(applied[2].getDescription()).isEqualTo("transactions user pagination index");
        assertThat(applied[2].getState().isApplied()).isTrue();
    }

    @Override
    protected void cleanDatabase() {
        // No-op: schema metadata verification does not require table truncation
    }

    @Test
    @DisplayName("wallet_db contains all required tables, constraints, triggers, and indexes")
    void shouldContainAllWalletTablesAndConstraints() {
        List<String> tables =
                jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema ="
                                + " 'public'",
                        String.class);

        assertThat(tables)
                .contains(
                        "balances",
                        "ledger_entries",
                        "transactions",
                        "processed_events",
                        "outbox_events",
                        "order_settlements");

        // Verify ledger_entries has NO updated_at column (immutability design)
        List<String> ledgerColumns =
                jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_name ="
                                + " 'ledger_entries'",
                        String.class);
        assertThat(ledgerColumns).doesNotContain("updated_at");
        assertThat(ledgerColumns).contains("created_at", "source_type", "source_id");

        // Verify foreign key constraint linking ledger_entries to balances
        List<String> foreignKeys =
                jdbcTemplate.queryForList(
                        "SELECT constraint_name FROM information_schema.table_constraints WHERE"
                                + " table_name = 'ledger_entries' AND constraint_type ="
                                + " 'FOREIGN KEY'",
                        String.class);
        assertThat(foreignKeys).contains("fk_ledger_entries_balance");

        // Verify composite unique index on balances(user_id, asset)
        List<String> balanceIndexes =
                jdbcTemplate.queryForList(
                        "SELECT indexname FROM pg_indexes WHERE tablename = 'balances'",
                        String.class);
        assertThat(balanceIndexes).contains("uq_balances_user_asset", "idx_balances_user");

        // Verify composite index on ledger_entries(user_id, asset, created_at DESC)
        List<String> ledgerIndexes =
                jdbcTemplate.queryForList(
                        "SELECT indexname FROM pg_indexes WHERE tablename = 'ledger_entries'",
                        String.class);
        assertThat(ledgerIndexes)
                .contains("idx_ledger_entries_user_asset", "idx_ledger_entries_source");

        // Verify append-only immutability triggers on ledger_entries
        List<String> triggers =
                jdbcTemplate.queryForList(
                        "SELECT tgname FROM pg_trigger WHERE tgrelid = 'ledger_entries'::regclass"
                                + " AND NOT tgisinternal",
                        String.class);
        assertThat(triggers)
                .contains("trg_ledger_entries_immutable", "trg_ledger_entries_immutable_truncate");

        // Verify immutability trigger function exists in pg_proc
        Integer triggerFunctionCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_proc WHERE proname ="
                                + " 'prevent_ledger_entry_mutation'",
                        Integer.class);
        assertThat(triggerFunctionCount).isGreaterThanOrEqualTo(1);

        // Verify partial index on outbox events
        Integer outboxIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'outbox_events' AND"
                                + " indexname = 'idx_outbox_events_pending'",
                        Integer.class);
        assertThat(outboxIndexCount).isEqualTo(1);

        // Verify partial unique index on transactions.tx_hash
        Integer txHashIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'transactions' AND"
                                + " indexname = 'uq_transactions_tx_hash'",
                        Integer.class);
        assertThat(txHashIndexCount).isEqualTo(1);

        // Verify composite keyset pagination index on transactions(user_id, created_at DESC, id
        // DESC)
        Integer paginationIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'transactions' AND"
                                + " indexname = 'idx_transactions_user_pagination'",
                        Integer.class);
        assertThat(paginationIndexCount).isEqualTo(1);
    }
}
