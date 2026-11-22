package com.cryptoexchange.marketdata.client.binance.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.model.Symbol;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BinancePropertiesTest {

    @Test
    void shouldBuildCombinedStreamUrlCorrectly() {
        BinanceProperties properties = new BinanceProperties();
        properties.setWsBaseUrl("wss://stream.binance.com:9443");
        properties.setSymbols(List.of("BTC_USDT", "ETH_USDT"));
        properties.setStreams(List.of("trade", "kline_1m"));

        String url = properties.buildCombinedStreamUrl();

        assertThat(url)
                .isEqualTo(
                        "wss://stream.binance.com:9443/stream?streams="
                                + "btcusdt@trade/btcusdt@kline_1m/ethusdt@trade/ethusdt@kline_1m");
    }

    @Test
    void shouldHandleTrailingSlashInBaseUrl() {
        BinanceProperties properties = new BinanceProperties();
        properties.setWsBaseUrl("wss://stream.binance.com:9443/");
        properties.setSymbols(List.of("BTC_USDT"));
        properties.setStreams(List.of("ticker"));

        String url = properties.buildCombinedStreamUrl();

        assertThat(url).isEqualTo("wss://stream.binance.com:9443/stream?streams=btcusdt@ticker");
    }

    @Test
    void shouldHandleEmptySymbolsOrStreams() {
        BinanceProperties properties = new BinanceProperties();
        properties.setWsBaseUrl("wss://stream.binance.com:9443");
        properties.setSymbols(List.of());
        properties.setStreams(List.of());

        String url = properties.buildCombinedStreamUrl();

        assertThat(url).isEqualTo("wss://stream.binance.com:9443/stream");
    }

    @Test
    void shouldGenerateSymbolLookupMap() {
        BinanceProperties properties = new BinanceProperties();
        properties.setSymbols(List.of("BTC_USDT", "ETH_USDT"));

        Map<String, Symbol> map = properties.getSymbolLookupMap();

        assertThat(map)
                .containsEntry("btcusdt", Symbol.of("BTC_USDT"))
                .containsEntry("BTCUSDT", Symbol.of("BTC_USDT"))
                .containsEntry("ethusdt", Symbol.of("ETH_USDT"))
                .containsEntry("ETHUSDT", Symbol.of("ETH_USDT"));
    }

    @Test
    void shouldNormalizeWireSymbolCorrectly() {
        assertThat(BinanceProperties.toWireSymbol("BTC_USDT")).isEqualTo("btcusdt");
        assertThat(BinanceProperties.toWireSymbol(" eth_usdt ")).isEqualTo("ethusdt");
        assertThat(BinanceProperties.toWireSymbol(null)).isEmpty();
        assertThat(BinanceProperties.toWireSymbol("   ")).isEmpty();
    }

    @Test
    void shouldSetAndGetProperties() {
        BinanceProperties properties = new BinanceProperties();
        properties.setRolloverInterval(Duration.ofHours(12));
        properties.setWatchdogTimeout(Duration.ofMinutes(5));
        properties.setRestBaseUrl("https://custom-api.binance.com");

        BinanceProperties.ReconnectProperties reconnect =
                new BinanceProperties.ReconnectProperties();
        reconnect.setInitialBackoff(Duration.ofMillis(500));
        reconnect.setMultiplier(1.5);
        reconnect.setMaxBackoff(Duration.ofSeconds(15));
        reconnect.setHealthyThreshold(Duration.ofSeconds(30));
        properties.setReconnect(reconnect);

        BinanceProperties.SeedProperties seed = new BinanceProperties.SeedProperties();
        seed.setEnabled(false);
        seed.setDays(14);
        seed.setBatchSize(500);
        seed.setPacingDelay(Duration.ofMillis(200));
        seed.setRateLimitWeightThreshold(4000);
        properties.setSeed(seed);

        assertThat(properties.getRestBaseUrl()).isEqualTo("https://custom-api.binance.com");
        assertThat(properties.getRolloverInterval()).isEqualTo(Duration.ofHours(12));
        assertThat(properties.getWatchdogTimeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.getReconnect().getInitialBackoff()).isEqualTo(Duration.ofMillis(500));
        assertThat(properties.getReconnect().getMultiplier()).isEqualTo(1.5);
        assertThat(properties.getReconnect().getMaxBackoff()).isEqualTo(Duration.ofSeconds(15));
        assertThat(properties.getReconnect().getHealthyThreshold())
                .isEqualTo(Duration.ofSeconds(30));

        assertThat(properties.getSeed().isEnabled()).isFalse();
        assertThat(properties.getSeed().getDays()).isEqualTo(14);
        assertThat(properties.getSeed().getBatchSize()).isEqualTo(500);
        assertThat(properties.getSeed().getPacingDelay()).isEqualTo(Duration.ofMillis(200));
        assertThat(properties.getSeed().getRateLimitWeightThreshold()).isEqualTo(4000);
    }

    @Test
    void shouldThrowIllegalArgumentExceptionWhenSymbolFormatIsInvalidInLookupMap() {
        BinanceProperties properties = new BinanceProperties();
        properties.setSymbols(List.of("BTCUSDT"));

        assertThatThrownBy(properties::getSymbolLookupMap)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Configured symbol 'BTCUSDT' is invalid");
    }

    @Test
    void shouldThrowIllegalArgumentExceptionWhenSymbolFormatIsInvalidInUrlBuilder() {
        BinanceProperties properties = new BinanceProperties();
        properties.setSymbols(List.of("btcusdt"));

        assertThatThrownBy(properties::buildCombinedStreamUrl)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Configured symbol 'btcusdt' is invalid");
    }

    @Test
    void shouldConvertSymbolToRestFormat() {
        assertThat(BinanceProperties.toRestSymbol("BTC_USDT")).isEqualTo("BTCUSDT");
        assertThat(BinanceProperties.toRestSymbol("eth_usdt")).isEqualTo("ETHUSDT");
        assertThat(BinanceProperties.toRestSymbol(null)).isEqualTo("");
        assertThat(BinanceProperties.toRestSymbol("   ")).isEqualTo("");
    }
}
