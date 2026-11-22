package com.cryptoexchange.marketdata.client.binance.config;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Spring configuration providing HTTP client beans for Binance REST interactions. */
@Configuration
public class BinanceClientConfig {

    @Bean
    public HttpClient binanceHttpClient() {
        return HttpClient.newBuilder()
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }
}
