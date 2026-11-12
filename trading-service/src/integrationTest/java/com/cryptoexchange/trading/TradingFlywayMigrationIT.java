package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class TradingFlywayMigrationIT extends AbstractTradingIT {

    @Autowired private Flyway flyway;

    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Flyway applies V1 and V2 migrations successfully on trading_db")
    void shouldApplyMigrationsSuccessfully() {
        MigrationInfo[] applied = flyway.info().applied();
        assertThat(applied).hasSizeGreaterThanOrEqualTo(2);
        assertThat(applied[0].getVersion().getVersion()).isEqualTo("1");
        assertThat(applied[0].getDescription()).isEqualTo("init");
        assertThat(applied[0].getState().isApplied()).isTrue();

        assertThat(applied[1].getVersion().getVersion()).isEqualTo("2");
        assertThat(applied[1].getDescription()).isEqualTo("seed trading pairs");
        assertThat(applied[1].getState().isApplied()).isTrue();
    }

    @Test
    @DisplayName("trading_pairs table contains seeded active pairs")
    void shouldContainSeededTradingPairs() {
        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM trading_pairs WHERE status = 'TRADING'",
                        Integer.class);
        assertThat(count).isEqualTo(3);

        List<String> symbols =
                jdbcTemplate.queryForList(
                        "SELECT symbol FROM trading_pairs ORDER BY symbol ASC", String.class);
        assertThat(symbols).containsExactly("BTC_USDT", "ETH_USDT", "SOL_USDT");
    }

    @Test
    @DisplayName("trading_db contains all required tables and indexes")
    void shouldContainAllTradingTablesAndIndexes() {
        List<String> tables =
                jdbcTemplate.queryForList(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema ="
                                + " 'public'",
                        String.class);

        assertThat(tables)
                .contains("trading_pairs", "orders", "trades", "processed_events", "outbox_events");

        // Verify partial unique index on orders client_order_id
        Integer orderClientIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'orders' AND indexname ="
                                + " 'uq_orders_user_client_order_id'",
                        Integer.class);
        assertThat(orderClientIndexCount).isEqualTo(1);

        // Verify filled_quote_quantity column exists and filled_quote_qty does not
        List<String> orderColumns =
                jdbcTemplate.queryForList(
                        "SELECT column_name FROM information_schema.columns WHERE table_name = 'orders'",
                        String.class);
        assertThat(orderColumns).contains("filled_quote_quantity", "filled_quantity");
        assertThat(orderColumns).doesNotContain("filled_quote_qty");

        // Verify partial index on pending outbox events
        Integer outboxIndexCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE tablename = 'outbox_events' AND"
                                + " indexname = 'idx_outbox_events_pending'",
                        Integer.class);
        assertThat(outboxIndexCount).isEqualTo(1);
    }
}
