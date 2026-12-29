package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.gateway.config.GatewayApiDocsConfiguration;
import com.cryptoexchange.gateway.filter.ApiDocsSecurityHeadersFilter;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.scalar.maven.webflux.ScalarWebFluxController;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Integration tests verifying fail-closed default behavior when {@code API_DOCS_ENABLED} is not set
 * (defaults to {@code false}): zero docs routes, zero Scalar/docs beans, and zero public allowlist
 * entries.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApiDocsDisabledIT {

    private static WireMockServer wireMockServer;
    private static KeyPair testKeyPair;

    @LocalServerPort private int port;

    @Autowired private RouteLocator routeLocator;
    @Autowired private ApplicationContext applicationContext;

    private WebTestClient webTestClient;

    @BeforeAll
    static void startServers() throws Exception {
        wireMockServer = new WireMockServer(wireMockConfig().dynamicPort());
        wireMockServer.start();

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        testKeyPair = kpg.generateKeyPair();
    }

    @AfterAll
    static void stopServers() {
        if (wireMockServer != null) {
            wireMockServer.stop();
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        // Deliberately do NOT set gateway.api-docs.enabled or scalar.enabled to verify fail-closed
        // defaults.
        registry.add("gateway.routes.auth-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.trading-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.wallet-service-url", () -> wireMockServer.baseUrl());
        registry.add("gateway.routes.market-data-service-url", () -> wireMockServer.baseUrl());
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
    }

    @BeforeEach
    void setUp() {
        wireMockServer.resetAll();
        webTestClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    private String createValidToken() {
        return TestJwtUtils.createToken(
                testKeyPair.getPrivate(),
                "10000000-0000-0000-0000-000000000001",
                "ROLE_USER",
                "crypto-exchange",
                Instant.now().plusSeconds(900));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/docs",
                "/docs/",
                "/docs/scalar.js",
                "/docs/anything",
                "/v3/api-docs/auth",
                "/v3/api-docs/trading",
                "/v3/api-docs/wallet",
                "/v3/api-docs/market-data"
            })
    @DisplayName(
            "Should neither whitelist nor route any API docs path when API_DOCS_ENABLED defaults to false")
    void shouldFailClosedForAllApiDocsPathsByDefault(String docsPath) {
        webTestClient.get().uri(docsPath).exchange().expectStatus().isUnauthorized();

        webTestClient
                .get()
                .uri(docsPath)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .exchange()
                .expectStatus()
                .isNotFound();

        assertThat(wireMockServer.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName("Should not register any API docs beans or proxy routes when disabled")
    void shouldNotRegisterAnyDocsBeansOrRoutesWhenDisabled() {
        assertThat(applicationContext.getBeansOfType(ScalarWebFluxController.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(GatewayApiDocsConfiguration.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(ApiDocsSecurityHeadersFilter.class)).isEmpty();

        List<Route> routes = routeLocator.getRoutes().collectList().block();
        assertThat(routes).isNotNull();
        List<String> routeIds = routes.stream().map(Route::getId).toList();
        assertThat(routeIds)
                .doesNotContain(
                        "api-docs-auth-route",
                        "api-docs-trading-route",
                        "api-docs-wallet-route",
                        "api-docs-market-data-route");
    }
}
