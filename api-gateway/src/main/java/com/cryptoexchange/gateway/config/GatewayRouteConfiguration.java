package com.cryptoexchange.gateway.config;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties;
import com.cryptoexchange.gateway.ratelimit.IpRateLimiterGatewayFilterFactory;
import com.cryptoexchange.gateway.ratelimit.IpRateLimiterGatewayFilterFactory.Config;
import com.cryptoexchange.gateway.ratelimit.RateLimitAction;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Spring Cloud Gateway route definitions using RouteLocatorBuilder Java DSL. */
@Configuration
@EnableConfigurationProperties({
    GatewayRoutesProperties.class,
    GatewaySecurityProperties.class,
    GatewayRateLimitProperties.class
})
public class GatewayRouteConfiguration {

    private final GatewayRoutesProperties properties;
    private final GatewayRateLimitProperties rateLimitProperties;
    private final IpRateLimiterGatewayFilterFactory rateLimiterFilter;

    public GatewayRouteConfiguration(
            GatewayRoutesProperties properties,
            GatewayRateLimitProperties rateLimitProperties,
            IpRateLimiterGatewayFilterFactory rateLimiterFilter) {
        this.properties = properties;
        this.rateLimitProperties = rateLimitProperties;
        this.rateLimiterFilter = rateLimiterFilter;
    }

    @Bean
    public RouteLocator customRouteLocator(RouteLocatorBuilder builder) {
        RouteLocatorBuilder.Builder routes = builder.routes();

        if (rateLimitProperties.enabled()) {
            registerRateLimitedAuthRoute(
                    routes,
                    "auth-login-route",
                    "/api/v1/auth/login",
                    new Config(RateLimitAction.LOGIN, rateLimitProperties.auth().login()));

            registerRateLimitedAuthRoute(
                    routes,
                    "auth-register-route",
                    "/api/v1/auth/register",
                    new Config(RateLimitAction.REGISTER, rateLimitProperties.auth().register()));
        }

        registerServiceRoute(routes, "auth-service-route", "auth", properties.authServiceUrl());
        registerServiceRoute(
                routes, "trading-service-route", "trading", properties.tradingServiceUrl());
        registerServiceRoute(
                routes, "wallet-service-route", "wallet", properties.walletServiceUrl());
        registerServiceRoute(
                routes, "market-data-service-route", "market", properties.marketDataServiceUrl());
        return routes.build();
    }

    private void registerRateLimitedAuthRoute(
            RouteLocatorBuilder.Builder routes, String routeId, String path, Config config) {
        routes.route(
                routeId,
                r ->
                        r.path(path, path + "/")
                                .filters(
                                        f ->
                                                f.filter(rateLimiterFilter.apply(config))
                                                        .rewritePath(
                                                                "/api/v1/auth/(?<segment>[^/?#]+)/?",
                                                                "/${segment}"))
                                .uri(properties.authServiceUrl()));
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
