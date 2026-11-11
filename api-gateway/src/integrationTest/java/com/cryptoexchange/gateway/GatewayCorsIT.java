package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayCorsIT {

    private static WireMockServer wireMockServer;
    private static KeyPair testKeyPair;

    @LocalServerPort private int port;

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

    @Test
    @DisplayName("Should return 200 OK and expected CORS headers for valid OPTIONS preflight")
    void preflight_whenValidOrigin_shouldReturn200AndCorsHeaders() {
        webTestClient
                .options()
                .uri("/api/v1/auth/login")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(
                        HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                        "Authorization, Content-Type, " + HeaderConstants.X_TRACE_ID)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600")
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS,
                        methods -> {
                            assertThat(methods)
                                    .contains("GET")
                                    .contains("POST")
                                    .contains("PUT")
                                    .contains("PATCH")
                                    .contains("DELETE")
                                    .contains("OPTIONS");
                        })
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                        headers -> {
                            assertThat(headers)
                                    .contains("Authorization")
                                    .contains("Content-Type")
                                    .contains(HeaderConstants.X_TRACE_ID);
                        });
    }

    @Test
    @DisplayName("Should reject preflight OPTIONS from untrusted origin with 403 Forbidden")
    void preflight_whenUntrustedOrigin_shouldReturnForbidden() {
        webTestClient
                .options()
                .uri("/api/v1/market/ticker")
                .header(HttpHeaders.ORIGIN, "http://malicious-site.com")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    @DisplayName("Should include CORS and exposed headers on actual cross-origin request")
    void actualRequest_whenValidOrigin_shouldIncludeCorsAndExposedHeaders() {
        wireMockServer.stubFor(
                get(urlEqualTo("/ticker"))
                        .willReturn(
                                okJson("{\"symbol\":\"BTC_USDT\",\"lastPrice\":\"65000.00\"}")
                                        .withHeader("Content-Type", "application/json")
                                        .withHeader(HeaderConstants.X_RATE_LIMIT_LIMIT, "100")
                                        .withHeader(HeaderConstants.X_RATE_LIMIT_REMAINING, "99")
                                        .withHeader(
                                                HeaderConstants.X_RATE_LIMIT_RESET, "1700000000")));

        webTestClient
                .get()
                .uri("/api/v1/market/ticker")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true")
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        exposed -> {
                            assertThat(exposed)
                                    .contains(HeaderConstants.X_RATE_LIMIT_LIMIT)
                                    .contains(HeaderConstants.X_RATE_LIMIT_REMAINING)
                                    .contains(HeaderConstants.X_RATE_LIMIT_RESET)
                                    .contains(HeaderConstants.X_TRACE_ID);
                        })
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_LIMIT, "100")
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_REMAINING, "99")
                .expectHeader()
                .valueEquals(HeaderConstants.X_RATE_LIMIT_RESET, "1700000000")
                .expectHeader()
                .exists(HeaderConstants.X_TRACE_ID);
    }

    @Test
    @DisplayName(
            "Should reject actual cross-origin request from untrusted origin with 403 Forbidden")
    void actualRequest_whenUntrustedOrigin_shouldReturnForbidden() {
        webTestClient
                .get()
                .uri("/api/v1/market/ticker")
                .header(HttpHeaders.ORIGIN, "http://malicious-site.com")
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }
}
