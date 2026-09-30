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
        if (authServiceUrl == null || authServiceUrl.isBlank()) {
            authServiceUrl = "http://auth-service:8081";
        }
        if (tradingServiceUrl == null || tradingServiceUrl.isBlank()) {
            tradingServiceUrl = "http://trading-service:8082";
        }
        if (walletServiceUrl == null || walletServiceUrl.isBlank()) {
            walletServiceUrl = "http://wallet-service:8083";
        }
        if (marketDataServiceUrl == null || marketDataServiceUrl.isBlank()) {
            marketDataServiceUrl = "http://market-data-service:8084";
        }
        if (marketDataWsUrl == null || marketDataWsUrl.isBlank()) {
            marketDataWsUrl = "ws://market-data-service:8084";
        }
    }
}
