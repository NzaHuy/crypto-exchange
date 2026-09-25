package com.cryptoexchange.gateway.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration properties binding downstream service URLs for API Gateway routing. */
@Getter
@Setter
@ConfigurationProperties(prefix = "gateway.routes")
public class GatewayRoutesProperties {

    private String authServiceUrl = "http://auth-service:8081";
    private String tradingServiceUrl = "http://trading-service:8082";
    private String walletServiceUrl = "http://wallet-service:8083";
    private String marketDataServiceUrl = "http://market-data-service:8084";
    private String marketDataWsUrl = "ws://market-data-service:8084";
}
