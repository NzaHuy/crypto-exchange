package com.cryptoexchange.gateway.config;

import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties;
import com.cryptoexchange.gateway.ratelimit.GatewayRateLimitProperties.TokenBucketLimit;
import com.cryptoexchange.gateway.ratelimit.IpRateLimiterGatewayFilterFactory;
import com.cryptoexchange.gateway.ratelimit.IpRateLimiterGatewayFilterFactory.Config;
import com.cryptoexchange.gateway.ratelimit.RateLimitAction;
import com.cryptoexchange.gateway.ratelimit.UserRateLimitGatewayFilterFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

/** Spring Cloud Gateway route definitions using RouteLocatorBuilder Java DSL. */
@Configuration
@EnableConfigurationProperties({
    GatewayApiDocsProperties.class,
    GatewayRoutesProperties.class,
    GatewaySecurityProperties.class,
    GatewayRateLimitProperties.class
})
public class GatewayRouteConfiguration {

    private final GatewayRoutesProperties properties;
    private final GatewayRateLimitProperties rateLimitProperties;
    private final IpRateLimiterGatewayFilterFactory ipRateLimiterFilter;
    private final UserRateLimitGatewayFilterFactory userRateLimiterFilter;

    public GatewayRouteConfiguration(
            GatewayRoutesProperties properties,
            GatewayRateLimitProperties rateLimitProperties,
            IpRateLimiterGatewayFilterFactory ipRateLimiterFilter,
            UserRateLimitGatewayFilterFactory userRateLimiterFilter) {
        this.properties = properties;
        this.rateLimitProperties = rateLimitProperties;
        this.ipRateLimiterFilter = ipRateLimiterFilter;
        this.userRateLimiterFilter = userRateLimiterFilter;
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
                    "auth-login-2fa-route",
                    "/api/v1/auth/login/2fa",
                    new Config(RateLimitAction.TWO_FACTOR, rateLimitProperties.auth().twoFactor()));

            registerRateLimitedAuthRoute(
                    routes,
                    "auth-2fa-disable-route",
                    "/api/v1/auth/2fa/disable",
                    new Config(
                            RateLimitAction.TWO_FACTOR_DISABLE,
                            rateLimitProperties.auth().twoFactor()));

            registerRateLimitedAuthRoute(
                    routes,
                    "auth-register-route",
                    "/api/v1/auth/register",
                    new Config(RateLimitAction.REGISTER, rateLimitProperties.auth().register()));
        }

        registerServiceRoute(routes, "auth-service-route", "auth", properties.authServiceUrl());

        if (rateLimitProperties.enabled()) {
            registerOrderPlacementRoute(routes);
            registerPublicTradingRoute(routes);
            registerRateLimitedServiceRoute(
                    routes,
                    "trading-service-route",
                    "trading",
                    properties.tradingServiceUrl(),
                    RateLimitAction.GENERAL,
                    rateLimitProperties.authenticated().general(),
                    false);
            registerRateLimitedServiceRoute(
                    routes,
                    "wallet-service-route",
                    "wallet",
                    properties.walletServiceUrl(),
                    RateLimitAction.GENERAL,
                    rateLimitProperties.authenticated().general(),
                    false);
        } else {
            registerServiceRoute(
                    routes, "trading-service-route", "trading", properties.tradingServiceUrl());
            registerServiceRoute(
                    routes, "wallet-service-route", "wallet", properties.walletServiceUrl());
        }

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
                                                f.filter(ipRateLimiterFilter.apply(config))
                                                        .rewritePath(
                                                                "/api/v1/auth/(?<segment>(?:[^/?#]+/)*[^/?#]+)/?$",
                                                                "/${segment}"))
                                .uri(properties.authServiceUrl()));
    }

    private void registerOrderPlacementRoute(RouteLocatorBuilder.Builder routes) {
        routes.route(
                "trading-order-placement-route",
                r ->
                        r.order(10)
                                .path("/api/v1/trading/orders", "/api/v1/trading/orders/")
                                .and()
                                .method(HttpMethod.POST)
                                .filters(
                                        f ->
                                                f.filter(
                                                                userRateLimiterFilter.apply(
                                                                        RateLimitAction.ORDERS,
                                                                        rateLimitProperties
                                                                                .authenticated()
                                                                                .orders(),
                                                                        true))
                                                        .rewritePath(
                                                                "/api/v1/trading/(?<segment>[^/?#]+)/?",
                                                                "/${segment}"))
                                .uri(properties.tradingServiceUrl()));
    }

    private void registerPublicTradingRoute(RouteLocatorBuilder.Builder routes) {
        routes.route(
                "trading-public-route",
                r ->
                        r.order(20)
                                .path("/api/v1/trading/pairs/**")
                                .and()
                                .method(HttpMethod.GET)
                                .filters(
                                        f ->
                                                f.rewritePath(
                                                        "/api/v1/trading/(?<segment>.*)",
                                                        "/${segment}"))
                                .uri(properties.tradingServiceUrl()));
    }

    private void registerRateLimitedServiceRoute(
            RouteLocatorBuilder.Builder routes,
            String routeId,
            String serviceName,
            String targetUri,
            RateLimitAction action,
            TokenBucketLimit limit,
            boolean failClosed) {
        String pathPattern = "/api/v1/" + serviceName + "/**";
        String rewriteRegex = "/api/v1/" + serviceName + "(?:/(?<segment>.*))?";

        routes.route(
                routeId,
                r ->
                        r.order(30)
                                .path(pathPattern)
                                .filters(
                                        f ->
                                                f.filter(
                                                                userRateLimiterFilter.apply(
                                                                        action, limit, failClosed))
                                                        .rewritePath(rewriteRegex, "/${segment}"))
                                .uri(targetUri));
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
