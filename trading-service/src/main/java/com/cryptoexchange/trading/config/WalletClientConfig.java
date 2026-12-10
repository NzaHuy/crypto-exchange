package com.cryptoexchange.trading.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Configures the synchronous RestClient used to communicate with Wallet Service. */
@Configuration(proxyBeanMethods = false)
public class WalletClientConfig {

    @Bean
    public RestClient walletRestClient(
            RestClient.Builder restClientBuilder,
            @Value("${trading.wallet-service.base-url:http://localhost:8083}") String baseUrl,
            @Value("${trading.wallet-service.connect-timeout:1s}") Duration connectTimeout,
            @Value("${trading.wallet-service.read-timeout:3s}") Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return restClientBuilder.baseUrl(baseUrl).requestFactory(requestFactory).build();
    }
}
