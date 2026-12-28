package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.scalar.maven.webflux.ScalarWebFluxActuatorEndpoint;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Integration tests verifying self-hosted Scalar UI, exact-match GET-only OpenAPI spec proxy
 * routes, header hygiene, rate-limiter bypass, and perimeter security when API docs are enabled.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApiDocsEnabledIT {

    private static final Set<String> API_DOCS_ROUTE_IDS =
            Set.of(
                    "api-docs-auth-route",
                    "api-docs-trading-route",
                    "api-docs-wallet-route",
                    "api-docs-market-data-route");

    private static WireMockServer authWireMock;
    private static WireMockServer tradingWireMock;
    private static WireMockServer walletWireMock;
    private static WireMockServer marketDataWireMock;
    private static KeyPair testKeyPair;

    @LocalServerPort private int port;

    @Autowired private RouteLocator routeLocator;
    @Autowired private ApplicationContext applicationContext;

    private WebTestClient webTestClient;

    @BeforeAll
    static void startServers() throws Exception {
        authWireMock = new WireMockServer(wireMockConfig().dynamicPort());
        tradingWireMock = new WireMockServer(wireMockConfig().dynamicPort());
        walletWireMock = new WireMockServer(wireMockConfig().dynamicPort());
        // Bind marketDataWireMock to an explicit port so stop()/start() in the 503 test always
        // rebinds the exact port registered in GatewayRoutesProperties regardless of test order.
        marketDataWireMock = new WireMockServer(wireMockConfig().port(findFreePort()));

        authWireMock.start();
        tradingWireMock.start();
        walletWireMock.start();
        marketDataWireMock.start();

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        testKeyPair = kpg.generateKeyPair();
    }

    private static int findFreePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    @AfterAll
    static void stopServers() {
        stopQuietly(authWireMock);
        stopQuietly(tradingWireMock);
        stopQuietly(walletWireMock);
        stopQuietly(marketDataWireMock);
    }

    private static void stopQuietly(WireMockServer server) {
        if (server != null && server.isRunning()) {
            server.stop();
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("API_DOCS_ENABLED", () -> "true");
        registry.add("gateway.routes.auth-service-url", () -> authWireMock.baseUrl());
        registry.add("gateway.routes.trading-service-url", () -> tradingWireMock.baseUrl());
        registry.add("gateway.routes.wallet-service-url", () -> walletWireMock.baseUrl());
        registry.add("gateway.routes.market-data-service-url", () -> marketDataWireMock.baseUrl());
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
        // Point Redis to an unused loopback port with rate limiting enabled to prove docs routes
        // completely bypass userRateLimiterFilter without touching Redis.
        registry.add("gateway.rate-limit.enabled", () -> "true");
        registry.add("spring.data.redis.host", () -> "127.0.0.1");
        registry.add("spring.data.redis.port", () -> 1);
    }

    @BeforeEach
    void setUp() {
        authWireMock.resetAll();
        tradingWireMock.resetAll();
        walletWireMock.resetAll();
        marketDataWireMock.resetAll();
        webTestClient =
                WebTestClient.bindToServer()
                        .baseUrl("http://localhost:" + port)
                        .codecs(c -> c.defaultCodecs().maxInMemorySize(10 * 1024 * 1024))
                        .build();
    }

    private String createValidToken() {
        return TestJwtUtils.createToken(
                testKeyPair.getPrivate(),
                "10000000-0000-0000-0000-000000000001",
                "ROLE_USER",
                "crypto-exchange",
                Instant.now().plusSeconds(900));
    }

    private static WebTestClient.ResponseSpec expectDefensiveHeaders(
            WebTestClient.ResponseSpec spec, String expectedCacheControl) {
        return spec.expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader()
                .valueEquals("X-Frame-Options", "DENY")
                .expectHeader()
                .valueEquals("Referrer-Policy", "no-referrer")
                .expectHeader()
                .valueEquals(HttpHeaders.CACHE_CONTROL, expectedCacheControl);
    }

    private void assertZeroDownstreamCalls() {
        assertThat(authWireMock.getAllServeEvents()).isEmpty();
        assertThat(tradingWireMock.getAllServeEvents()).isEmpty();
        assertThat(walletWireMock.getAllServeEvents()).isEmpty();
        assertThat(marketDataWireMock.getAllServeEvents()).isEmpty();
    }

    @Test
    @DisplayName(
            "Should serve self-hosted Scalar HTML at GET /docs with all four service sources and offline defaults")
    void shouldServeScalarHtmlWithAllFourSourcesAndSecurityHeaders() {
        WebTestClient.ResponseSpec response =
                webTestClient
                        .get()
                        .uri("/docs")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .contentTypeCompatibleWith(MediaType.TEXT_HTML);

        String html =
                expectDefensiveHeaders(response, "no-store")
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(html).isNotNull();
        assertThat(html).contains("<title>Crypto Exchange API Documentation</title>");
        assertThat(html).contains("docs/scalar.js");
        assertThat(html).contains("\"/v3/api-docs/auth\"");
        assertThat(html).contains("\"/v3/api-docs/trading\"");
        assertThat(html).contains("\"/v3/api-docs/wallet\"");
        assertThat(html).contains("\"/v3/api-docs/market-data\"");
        assertThat(html).contains("\"Auth Service\"");
        assertThat(html).contains("\"Trading Service\"");
        assertThat(html).contains("\"Wallet Service\"");
        assertThat(html).contains("\"Market Data Service\"");
        assertThat(html).contains("\"default\":true");
        assertThat(html).contains("\"withDefaultFonts\":false");
        assertThat(html).contains("\"telemetry\":false");
        assertThat(html).contains("\"persistAuth\":true");
    }

    @Test
    @DisplayName("Should redirect GET /docs/ to /docs with defensive security headers")
    void shouldRedirectDocsTrailingSlashToCanonicalDocsPath() {
        WebTestClient.ResponseSpec response =
                webTestClient
                        .get()
                        .uri("/docs/")
                        .exchange()
                        .expectStatus()
                        .isFound()
                        .expectHeader()
                        .valueEquals(HttpHeaders.LOCATION, "/docs");

        expectDefensiveHeaders(response, "no-store");
    }

    @Test
    @DisplayName("Should serve self-hosted scalar.js bundle with cache and security headers")
    void shouldServeSelfHostedScalarJsBundle() {
        WebTestClient.ResponseSpec response =
                webTestClient
                        .get()
                        .uri("/docs/scalar.js")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .contentTypeCompatibleWith("application/javascript");

        byte[] jsBytes =
                expectDefensiveHeaders(response, "public, max-age=3600")
                        .expectBody()
                        .returnResult()
                        .getResponseBody();

        assertThat(jsBytes).isNotNull();
        assertThat(jsBytes.length).isGreaterThan(1000);
    }

    @ParameterizedTest
    @CsvSource({
        "/v3/api-docs/auth, Auth Service",
        "/v3/api-docs/trading, Trading Service",
        "/v3/api-docs/wallet, Wallet Service",
        "/v3/api-docs/market-data, Market Data Service"
    })
    @DisplayName(
            "Should proxy exact GET /v3/api-docs/{service} unauthenticated to matching service /v3/api-docs/external, stripping auth headers and bypassing rate limiter")
    void shouldProxyExactSpecRouteToMatchingDownstreamService(
            String gatewayPath, String expectedTitle) {
        WireMockServer expectedServer = serverFor(gatewayPath);
        expectedServer.stubFor(
                get(urlEqualTo("/v3/api-docs/external"))
                        .willReturn(
                                okJson(
                                        "{\"openapi\":\"3.0.1\",\"info\":{\"title\":\""
                                                + expectedTitle
                                                + "\"}}")));

        WebTestClient.ResponseSpec response =
                webTestClient
                        .get()
                        .uri(gatewayPath)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-irrelevant-token")
                        .header(HttpHeaders.COOKIE, "session=sensitive-cookie")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                        .expectHeader()
                        .doesNotExist("X-RateLimit-Limit");

        expectDefensiveHeaders(response, "no-store")
                .expectBody()
                .jsonPath("$.info.title")
                .isEqualTo(expectedTitle);

        expectedServer.verify(
                getRequestedFor(urlEqualTo("/v3/api-docs/external"))
                        .withoutHeader(HttpHeaders.AUTHORIZATION)
                        .withoutHeader(HttpHeaders.COOKIE));
    }

    private WireMockServer serverFor(String gatewayPath) {
        return switch (gatewayPath) {
            case "/v3/api-docs/auth" -> authWireMock;
            case "/v3/api-docs/trading" -> tradingWireMock;
            case "/v3/api-docs/wallet" -> walletWireMock;
            case "/v3/api-docs/market-data" -> marketDataWireMock;
            default -> throw new IllegalArgumentException("Unexpected path: " + gatewayPath);
        };
    }

    @Test
    @DisplayName("Should forward 404 when downstream external OpenAPI spec is disabled")
    void shouldForward404WhenDownstreamSpecIsDisabled() {
        authWireMock.stubFor(
                get(urlEqualTo("/v3/api-docs/external"))
                        .willReturn(
                                aResponse()
                                        .withStatus(404)
                                        .withHeader(
                                                HttpHeaders.CONTENT_TYPE,
                                                MediaType.APPLICATION_JSON_VALUE)
                                        .withBody("{\"status\":404,\"code\":\"NOT_FOUND\"}")));

        WebTestClient.ResponseSpec response =
                webTestClient.get().uri("/v3/api-docs/auth").exchange().expectStatus().isNotFound();

        expectDefensiveHeaders(response, "no-store");
    }

    @Test
    @DisplayName(
            "Should return 503 SERVICE_UNAVAILABLE ApiErrorResponse with defensive headers when downstream spec service is unreachable")
    void shouldReturn503WhenDownstreamSpecServiceIsUnreachable() {
        marketDataWireMock.stop();
        try {
            WebTestClient.ResponseSpec spec =
                    webTestClient
                            .get()
                            .uri("/v3/api-docs/market-data")
                            .exchange()
                            .expectStatus()
                            .isEqualTo(503)
                            .expectHeader()
                            .contentType(MediaType.APPLICATION_JSON);

            ApiErrorResponse response =
                    expectDefensiveHeaders(spec, "no-store")
                            .expectBody(ApiErrorResponse.class)
                            .returnResult()
                            .getResponseBody();

            assertThat(response).isNotNull();
            assertThat(response.status()).isEqualTo(503);
            assertThat(response.code()).isEqualTo("SERVICE_UNAVAILABLE");
        } finally {
            marketDataWireMock.start();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v3/api-docs/internal",
                "/v3/api-docs/wallet/internal",
                "/v3/api-docs/auth/../internal"
            })
    @DisplayName("Should block internal OpenAPI spec paths with 403 FORBIDDEN at perimeter")
    void shouldBlockInternalOpenApiPathsWith403(String internalPath) {
        ApiErrorResponse response =
                webTestClient
                        .get()
                        .uri(internalPath)
                        .exchange()
                        .expectStatus()
                        .isForbidden()
                        .expectHeader()
                        .contentType(MediaType.APPLICATION_JSON)
                        .expectBody(ApiErrorResponse.class)
                        .returnResult()
                        .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("FORBIDDEN");
        assertZeroDownstreamCalls();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v3/api-docs",
                "/v3/api-docs/",
                "/v3/api-docs/unknown",
                "/v3/api-docs/auth/",
                "/v3/api-docs/auth/extra",
                "/v3/api-docs/wallet/external",
                "/docs/unknown",
                "/docs/scalar.js/extra"
            })
    @DisplayName(
            "Should reject wildcard subpaths and unmapped docs paths with 401 unauthenticated and 404 authenticated")
    void shouldRejectWildcardAndUnmappedDocsPaths(String invalidPath) {
        webTestClient.get().uri(invalidPath).exchange().expectStatus().isUnauthorized();

        webTestClient
                .get()
                .uri(invalidPath)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .exchange()
                .expectStatus()
                .isNotFound();

        assertZeroDownstreamCalls();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/v3/api-docs/auth;x=1",
                "/docs;x=1",
                "/v3/api-docs//auth",
                "/docs/./scalar.js"
            })
    @DisplayName(
            "Should reject non-canonical path variants (matrix params, duplicate slashes, dot segments) unauthenticated with 401")
    void shouldRejectNonCanonicalDocsPathVariantsUnauthenticated(String nonCanonicalPath) {
        webTestClient
                .get()
                .uri(URI.create("http://localhost:" + port + nonCanonicalPath))
                .exchange()
                .expectStatus()
                .isUnauthorized();

        assertZeroDownstreamCalls();
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /v3/api-docs/auth, 404",
        "PUT, /v3/api-docs/trading, 404",
        "DELETE, /v3/api-docs/wallet, 404",
        "HEAD, /v3/api-docs/market-data, 404",
        "POST, /docs, 405",
        "DELETE, /docs/scalar.js, 405"
    })
    @DisplayName(
            "Should reject non-GET methods on API docs paths with 401 unauthenticated and 404/405 authenticated")
    void shouldRejectNonGetMethodsOnApiDocsPaths(
            String method, String path, int expectedAuthenticatedStatus) {
        HttpMethod httpMethod = HttpMethod.valueOf(method);

        webTestClient.method(httpMethod).uri(path).exchange().expectStatus().isUnauthorized();

        webTestClient
                .method(httpMethod)
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .exchange()
                .expectStatus()
                .isEqualTo(expectedAuthenticatedStatus);

        assertZeroDownstreamCalls();
    }

    @Test
    @DisplayName("Should not register or expose Scalar Actuator endpoint")
    void shouldNotExposeScalarActuatorEndpoint() {
        assertThat(applicationContext.getBeansOfType(ScalarWebFluxActuatorEndpoint.class))
                .isEmpty();
        webTestClient.get().uri("/actuator/scalar").exchange().expectStatus().isNotFound();
    }

    @Test
    @DisplayName(
            "Should register all four exact-match API docs proxy routes in RouteLocator with order -10")
    void shouldRegisterAllFourApiDocsProxyRoutes() {
        List<Route> routes = routeLocator.getRoutes().collectList().block();
        assertThat(routes).isNotNull();

        List<Route> apiDocsRoutes =
                routes.stream().filter(r -> API_DOCS_ROUTE_IDS.contains(r.getId())).toList();

        assertThat(apiDocsRoutes)
                .extracting(Route::getId)
                .containsExactlyInAnyOrderElementsOf(API_DOCS_ROUTE_IDS);
        assertThat(apiDocsRoutes).allSatisfy(route -> assertThat(route.getOrder()).isEqualTo(-10));
    }
}
