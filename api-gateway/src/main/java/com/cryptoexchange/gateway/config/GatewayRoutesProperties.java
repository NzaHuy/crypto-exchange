package com.cryptoexchange.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuration properties binding downstream service URLs for API Gateway routing. */
@ConfigurationProperties(prefix = "gateway.routes")
public record GatewayRoutesProperties(
        @DefaultValue("http://auth-service:8081") String authServiceUrl,
        @DefaultValue("http://trading-service:8082") String tradingServiceUrl,
        @DefaultValue("http://wallet-service:8083") String walletServiceUrl,
        @DefaultValue("http://market-data-service:8084") String marketDataServiceUrl,
        @DefaultValue("ws://market-data-service:8084") String marketDataWsUrl) {

    public GatewayRoutesProperties {
        authServiceUrl = defaultIfBlank(authServiceUrl, "http://auth-service:8081");
        tradingServiceUrl = defaultIfBlank(tradingServiceUrl, "http://trading-service:8082");
        walletServiceUrl = defaultIfBlank(walletServiceUrl, "http://wallet-service:8083");
        marketDataServiceUrl =
                defaultIfBlank(marketDataServiceUrl, "http://market-data-service:8084");
        marketDataWsUrl = defaultIfBlank(marketDataWsUrl, "ws://market-data-service:8084");
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        return (value == null || value.isBlank()) ? defaultValue : value;
    }
}
