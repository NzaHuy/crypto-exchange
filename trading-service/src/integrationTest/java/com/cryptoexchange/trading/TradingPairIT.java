package com.cryptoexchange.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class TradingPairIT extends AbstractTradingIT {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TradingPairRepository tradingPairRepository;

    @Test
    @DisplayName("GET /pairs returns 200 OK with all 3 seeded active trading pairs")
    void shouldReturnSeededPairsOnGetPairs() throws Exception {
        mockMvc.perform(get("/pairs").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].id").value("01930000-0000-7000-8000-000000000001"))
                .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data[0].displaySymbol").value("BTC/USDT"))
                .andExpect(jsonPath("$.data[0].baseAsset").value("BTC"))
                .andExpect(jsonPath("$.data[0].quoteAsset").value("USDT"))
                .andExpect(jsonPath("$.data[0].status").value("TRADING"))
                .andExpect(jsonPath("$.data[0].pricePrecision").value(2))
                .andExpect(jsonPath("$.data[0].quantityPrecision").value(5))
                .andExpect(jsonPath("$.data[0].tickSize").value("0.01000000"))
                .andExpect(jsonPath("$.data[0].stepSize").value("0.00001000"))
                .andExpect(jsonPath("$.data[0].minQuantity").value("0.00001000"))
                .andExpect(jsonPath("$.data[0].maxQuantity").value("100.00000000"))
                .andExpect(jsonPath("$.data[0].minPrice").value("1000.00000000"))
                .andExpect(jsonPath("$.data[0].maxPrice").value("1000000.00000000"))
                .andExpect(jsonPath("$.data[0].minNotional").value("5.00000000"))
                .andExpect(jsonPath("$.data[0].makerFeeRate").value("0.001000"))
                .andExpect(jsonPath("$.data[0].takerFeeRate").value("0.001000"))
                .andExpect(jsonPath("$.data[1].id").value("01930000-0000-7000-8000-000000000002"))
                .andExpect(jsonPath("$.data[1].symbol").value("ETH_USDT"))
                .andExpect(jsonPath("$.data[1].displaySymbol").value("ETH/USDT"))
                .andExpect(jsonPath("$.data[2].id").value("01930000-0000-7000-8000-000000000003"))
                .andExpect(jsonPath("$.data[2].symbol").value("SOL_USDT"))
                .andExpect(jsonPath("$.data[2].displaySymbol").value("SOL/USDT"));
    }

    @Test
    @DisplayName(
            "TradingPairRepository findByStatusOrderBySymbolAsc returns seeded pairs in alphabetical order")
    void shouldFindSeededPairsByStatusOrderBySymbolAsc() {
        var activePairs =
                tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING);
        assertThat(activePairs).hasSize(3);
        assertThat(activePairs.get(0).getSymbol()).isEqualTo("BTC_USDT");
        assertThat(activePairs.get(1).getSymbol()).isEqualTo("ETH_USDT");
        assertThat(activePairs.get(2).getSymbol()).isEqualTo("SOL_USDT");

        var haltedPairs =
                tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.HALTED);
        assertThat(haltedPairs).isEmpty();
    }

    @Test
    @DisplayName("GET /pairs returns only active TRADING pairs, excluding HALTED pairs")
    void shouldExcludeHaltedTradingPairs() throws Exception {
        UUID haltedId = UUID.fromString("01930000-0000-7000-8000-000000000099");
        jdbcTemplate.update(
                """
                INSERT INTO trading_pairs (
                    id, symbol, base_asset, quote_asset, status, price_precision, quantity_precision,
                    tick_size, step_size, min_quantity, min_notional, maker_fee_rate, taker_fee_rate,
                    created_at, updated_at
                ) VALUES (?, 'ADA_USDT', 'ADA', 'USDT', 'HALTED', 4, 2, 0.00010000, 0.01000000, 0.01000000, 5.00000000, 0.001000, 0.001000, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT (symbol) DO NOTHING
                """,
                haltedId);

        try {
            mockMvc.perform(get("/pairs").accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(3))
                    .andExpect(jsonPath("$.data[0].symbol").value("BTC_USDT"))
                    .andExpect(jsonPath("$.data[1].symbol").value("ETH_USDT"))
                    .andExpect(jsonPath("$.data[2].symbol").value("SOL_USDT"));

            var haltedPairs =
                    tradingPairRepository.findByStatusOrderBySymbolAsc(TradingPairStatus.HALTED);
            assertThat(haltedPairs).hasSize(1);
            assertThat(haltedPairs.get(0).getSymbol()).isEqualTo("ADA_USDT");
        } finally {
            jdbcTemplate.update("DELETE FROM trading_pairs WHERE id = ?", haltedId);
        }
    }

    @Test
    @DisplayName("GET /pairs/{symbol} returns 200 OK with single pair configuration")
    void shouldReturnSinglePairOnGetPairBySymbol() throws Exception {
        mockMvc.perform(get("/pairs/BTC_USDT").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data.id").value("01930000-0000-7000-8000-000000000001"))
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.displaySymbol").value("BTC/USDT"))
                .andExpect(jsonPath("$.data.baseAsset").value("BTC"))
                .andExpect(jsonPath("$.data.quoteAsset").value("USDT"))
                .andExpect(jsonPath("$.data.status").value("TRADING"))
                .andExpect(jsonPath("$.data.pricePrecision").value(2))
                .andExpect(jsonPath("$.data.quantityPrecision").value(5))
                .andExpect(jsonPath("$.data.tickSize").value("0.01000000"))
                .andExpect(jsonPath("$.data.stepSize").value("0.00001000"))
                .andExpect(jsonPath("$.data.minQuantity").value("0.00001000"))
                .andExpect(jsonPath("$.data.maxQuantity").value("100.00000000"))
                .andExpect(jsonPath("$.data.minPrice").value("1000.00000000"))
                .andExpect(jsonPath("$.data.maxPrice").value("1000000.00000000"))
                .andExpect(jsonPath("$.data.minNotional").value("5.00000000"))
                .andExpect(jsonPath("$.data.makerFeeRate").value("0.001000"))
                .andExpect(jsonPath("$.data.takerFeeRate").value("0.001000"));
    }

    @Test
    @DisplayName(
            "GET /pairs/{symbol} normalizes lowercase and hyphenated symbol (btc-usdt -> BTC_USDT)")
    void shouldNormalizeSymbolOnGetPairBySymbol() throws Exception {
        mockMvc.perform(get("/pairs/btc-usdt").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.data.symbol").value("BTC_USDT"))
                .andExpect(jsonPath("$.data.displaySymbol").value("BTC/USDT"));
    }

    @Test
    @DisplayName("GET /pairs/{symbol} returns 200 OK for HALTED trading pair")
    void shouldReturnHaltedTradingPairOnGetPairBySymbol() throws Exception {
        UUID haltedId = UUID.fromString("01930000-0000-7000-8000-000000000098");
        jdbcTemplate.update(
                """
                INSERT INTO trading_pairs (
                    id, symbol, base_asset, quote_asset, status, price_precision, quantity_precision,
                    tick_size, step_size, min_quantity, min_notional, maker_fee_rate, taker_fee_rate,
                    created_at, updated_at
                ) VALUES (?, 'DOT_USDT', 'DOT', 'USDT', 'HALTED', 4, 2, 0.00010000, 0.01000000, 0.01000000, 5.00000000, 0.001000, 0.001000, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT (symbol) DO NOTHING
                """,
                haltedId);

        try {
            mockMvc.perform(get("/pairs/dot-usdt").accept(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.data.symbol").value("DOT_USDT"))
                    .andExpect(jsonPath("$.data.displaySymbol").value("DOT/USDT"))
                    .andExpect(jsonPath("$.data.status").value("HALTED"));
        } finally {
            jdbcTemplate.update("DELETE FROM trading_pairs WHERE id = ?", haltedId);
        }
    }

    @Test
    @DisplayName("GET /pairs/{symbol} returns standardized RFC 7807 404 for unknown symbol")
    void shouldReturnStandardizedRfc7807NotFoundForUnknownSymbol() throws Exception {
        mockMvc.perform(get("/pairs/UNKNOWN_PAIR").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("TRADING_PAIR_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Trading pair not found: UNKNOWN_PAIR"))
                .andExpect(jsonPath("$.path").value("/pairs/UNKNOWN_PAIR"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNumber());
    }
}
