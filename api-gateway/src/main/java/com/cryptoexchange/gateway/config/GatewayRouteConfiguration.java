package com.cryptoexchange.gateway.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Spring Cloud Gateway route definitions using RouteLocatorBuilder Java DSL. */
@Configuration
@EnableConfigurationProperties(GatewayRoutesProperties.class)
public class GatewayRouteConfiguration {

    @Bean
    public RouteLocator customRouteLocator(
            RouteLocatorBuilder builder, GatewayRoutesProperties properties) {
        RouteLocatorBuilder.Builder routes = builder.routes();

        registerServiceRoute(routes, "auth-service-route", "auth", properties.getAuthServiceUrl());
        registerServiceRoute(
                routes, "trading-service-route", "trading", properties.getTradingServiceUrl());
        registerServiceRoute(
                routes, "wallet-service-route", "wallet", properties.getWalletServiceUrl());
        registerServiceRoute(
                routes,
                "market-data-service-route",
                "market",
                properties.getMarketDataServiceUrl());

        routes.route(
                "market-data-ws-route",
                r -> r.path("/ws", "/ws/**").uri(properties.getMarketDataWsUrl()));

        return routes.build();
    }

    private static void registerServiceRoute(
            RouteLocatorBuilder.Builder routes,
            String routeId,
            String serviceName,
            String targetUri) {
        String pathPattern = "/api/v1/" + serviceName + "/**";
        String rewriteRegex = "/api/v1/" + serviceName + "(?:/(?<segment>.*))?";

        routes.route(
                routeId,
                r ->
                        r.path(pathPattern)
                                .filters(f -> f.rewritePath(rewriteRegex, "/${segment}"))
                                .uri(targetUri));
    }
}
