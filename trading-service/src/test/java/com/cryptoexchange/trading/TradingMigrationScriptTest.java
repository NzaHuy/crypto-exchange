package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradingMigrationScriptTest {

    @Test
    @DisplayName("V1__init.sql exists and contains expected DDL for trading_db")
    void shouldContainExpectedTradingDdl() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/db/migration/V1__init.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE TABLE trading_pairs")
                    .contains("CREATE TABLE orders")
                    .contains("CREATE TABLE trades")
                    .contains("CREATE TABLE processed_events")
                    .contains("CREATE TABLE outbox_events")
                    .contains("UUID PRIMARY KEY NOT NULL")
                    .contains("NUMERIC(24,8)")
                    .contains("NUMERIC(32,8)")
                    .contains("filled_quote_quantity NUMERIC(32,8)")
                    .contains("'UNTRIGGERED'")
                    .contains("'TRIGGERED'")
                    .contains("CHECK (status IN ('TRADING', 'HALTED'))")
                    .contains("WHERE client_order_id IS NOT NULL")
                    .contains("WHERE status = 'PENDING'");
        }
    }

    @Test
    @DisplayName("V2__seed_trading_pairs.sql exists and contains expected seed data")
    void shouldContainExpectedTradingPairSeedData() throws Exception {
        try (InputStream stream =
                getClass().getResourceAsStream("/db/migration/V2__seed_trading_pairs.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("INSERT INTO trading_pairs")
                    .contains("01930000-0000-7000-8000-000000000001")
                    .contains("01930000-0000-7000-8000-000000000002")
                    .contains("01930000-0000-7000-8000-000000000003")
                    .contains("'BTC_USDT'")
                    .contains("'ETH_USDT'")
                    .contains("'SOL_USDT'")
                    .contains("'TRADING'");
        }
    }
}
