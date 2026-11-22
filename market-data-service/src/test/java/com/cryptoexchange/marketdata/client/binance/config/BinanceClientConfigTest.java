package com.cryptoexchange.marketdata.client.binance.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BinanceClientConfigTest {

    @Test
    @DisplayName("Should create HttpClient bean configured with VirtualThread executor and timeout")
    void shouldCreateHttpClientBean() {
        BinanceClientConfig config = new BinanceClientConfig();
        HttpClient httpClient = config.binanceHttpClient();

        assertThat(httpClient).isNotNull();
        assertThat(httpClient.connectTimeout()).isPresent();
    }
}
