package com.cryptoexchange.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MarketDataMigrationScriptTest {

    @Test
    @DisplayName("V1__init.sql exists and contains expected DDL for marketdata_db")
    void shouldContainExpectedMarketDataDdl() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/db/migration/V1__init.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE TABLE trades")
                    .contains("PRIMARY KEY (executed_at, trade_id, symbol)")
                    .contains("create_hypertable")
                    .contains("CREATE MATERIALIZED VIEW candles_1m")
                    .contains("CREATE TABLE processed_events")
                    .contains("event_id UUID NOT NULL");
        }
    }

    @Test
    @DisplayName(
            "V3__timescaledb_continuous_aggregates_and_policies.sql exists and contains expected DDL")
    void shouldContainExpectedContinuousAggregatesV3Ddl() throws Exception {
        try (InputStream stream =
                getClass()
                        .getResourceAsStream(
                                "/db/migration/V3__timescaledb_continuous_aggregates_and_policies.sql")) {
            assertThat(stream).isNotNull();
            String sql = new String(stream.readAllBytes(), StandardCharsets.UTF_8);

            assertThat(sql)
                    .contains("CREATE MATERIALIZED VIEW IF NOT EXISTS candles_5m")
                    .contains("CREATE MATERIALIZED VIEW IF NOT EXISTS candles_15m")
                    .contains("CREATE MATERIALIZED VIEW IF NOT EXISTS candles_1h")
                    .contains("CREATE MATERIALIZED VIEW IF NOT EXISTS candles_4h")
                    .contains("CREATE MATERIALIZED VIEW IF NOT EXISTS candles_1d")
                    .contains("CREATE INDEX IF NOT EXISTS idx_candles_1m_symbol_bucket")
                    .contains("CREATE INDEX IF NOT EXISTS idx_candles_5m_symbol_bucket")
                    .contains("CREATE INDEX IF NOT EXISTS idx_candles_15m_symbol_bucket")
                    .contains("CREATE INDEX IF NOT EXISTS idx_candles_1h_symbol_bucket")
                    .contains("CREATE INDEX IF NOT EXISTS idx_candles_4h_symbol_bucket")
                    .contains("CREATE INDEX IF NOT EXISTS idx_candles_1d_symbol_bucket")
                    .contains("add_continuous_aggregate_policy(\n    'candles_1m'")
                    .contains("add_continuous_aggregate_policy(\n    'candles_5m'")
                    .contains("add_continuous_aggregate_policy(\n    'candles_15m'")
                    .contains("add_continuous_aggregate_policy(\n    'candles_1h'")
                    .contains("add_continuous_aggregate_policy(\n    'candles_4h'")
                    .contains("add_continuous_aggregate_policy(\n    'candles_1d'");
        }
    }
}
