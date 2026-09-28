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
}
