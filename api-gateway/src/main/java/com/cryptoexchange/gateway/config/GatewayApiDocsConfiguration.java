package com.cryptoexchange.gateway.config;

import com.cryptoexchange.gateway.filter.ApiDocsSecurityHeadersFilter;
import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.server.RequestPredicates;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

/**
 * Conditional API documentation wiring activated strictly when {@code
 * gateway.api-docs.enabled=true}. Registers exact-match GET-only OpenAPI spec proxy routes,
 * canonical {@code /docs/} redirect, and defensive response headers while ensuring zero
 * documentation beans exist when disabled.
 */
@Configuration
@ConditionalOnProperty(prefix = "gateway.api-docs", name = "enabled", havingValue = "true")
public class GatewayApiDocsConfiguration {

    private static final int API_DOCS_ROUTE_ORDER = -10;

    @Bean
    public RouteLocator apiDocsRouteLocator(
            RouteLocatorBuilder builder, GatewayRoutesProperties properties) {
        RouteLocatorBuilder.Builder routes = builder.routes();
        registerApiDocsRoute(
                routes,
                "api-docs-auth-route",
                ApiDocsPaths.AUTH_SPEC_PATH,
                properties.authServiceUrl());
        registerApiDocsRoute(
                routes,
                "api-docs-trading-route",
                ApiDocsPaths.TRADING_SPEC_PATH,
                properties.tradingServiceUrl());
        registerApiDocsRoute(
                routes,
                "api-docs-wallet-route",
                ApiDocsPaths.WALLET_SPEC_PATH,
                properties.walletServiceUrl());
        registerApiDocsRoute(
                routes,
                "api-docs-market-data-route",
                ApiDocsPaths.MARKET_DATA_SPEC_PATH,
                properties.marketDataServiceUrl());
        return routes.build();
    }

    @Bean
    public RouterFunction<ServerResponse> docsTrailingSlashRedirect() {
        return RouterFunctions.route(
                RequestPredicates.GET(ApiDocsPaths.DOCS_TRAILING_SLASH_PATH),
                request ->
                        ServerResponse.status(HttpStatus.FOUND)
                                .location(URI.create(ApiDocsPaths.DOCS_PATH))
                                .build());
    }

    @Bean
    public ApiDocsSecurityHeadersFilter apiDocsSecurityHeadersFilter() {
        return new ApiDocsSecurityHeadersFilter();
    }

    private static void registerApiDocsRoute(
            RouteLocatorBuilder.Builder routes,
            String routeId,
            String gatewayPath,
            String targetUri) {
        routes.route(
                routeId,
                r ->
                        r.order(API_DOCS_ROUTE_ORDER)
                                .path(false, gatewayPath)
                                .and()
                                .method(HttpMethod.GET)
                                .filters(
                                        f ->
                                                f.setPath(
                                                                ApiDocsPaths
                                                                        .DOWNSTREAM_EXTERNAL_SPEC_PATH)
                                                        .removeRequestHeader(
                                                                HttpHeaders.AUTHORIZATION)
                                                        .removeRequestHeader(HttpHeaders.COOKIE))
                                .uri(targetUri));
    }
}
