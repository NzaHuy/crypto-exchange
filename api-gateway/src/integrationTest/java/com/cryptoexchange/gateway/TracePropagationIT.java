package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.constant.HeaderConstants;
import com.cryptoexchange.gateway.websocket.TestJwtUtils;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.tracing.sampling.probability=1.0",
            "gateway.rate-limit.enabled=false"
        })
class TracePropagationIT {

    @RegisterExtension
    static WireMockExtension wireMock =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static KeyPair testKeyPair;

    @Autowired private WebTestClient webTestClient;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        testKeyPair = kpg.generateKeyPair();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("gateway.routes.trading-service-url", () -> wireMock.baseUrl());
        registry.add("jwt.public-key", () -> TestJwtUtils.toPem(testKeyPair.getPublic()));
        registry.add("jwt.issuer", () -> "crypto-exchange");
    }

    private String createValidToken() {
        return TestJwtUtils.createToken(
                testKeyPair.getPrivate(),
                "test-user-id",
                "ROLE_USER",
                "crypto-exchange",
                Instant.now().plusSeconds(900));
    }

    @Test
    @DisplayName("Gateway should inject W3C traceparent header when none is provided in request")
    void shouldInjectTraceparentHeaderWhenNoneProvided() {
        wireMock.stubFor(
                get(urlEqualTo("/ping"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"status\":\"ok\"}")));

        webTestClient
                .get()
                .uri("/api/v1/trading/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("ok");

        wireMock.verify(
                getRequestedFor(urlEqualTo("/ping"))
                        .withHeader(
                                HeaderConstants.TRACEPARENT,
                                matching("^00-[a-f0-9]{32}-[a-f0-9]{16}-[a-f0-9]{2}$")));
    }

    @Test
    @DisplayName("Gateway should preserve and propagate existing W3C traceparent traceId")
    void shouldPropagateExistingTraceparentTraceId() {
        String existingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String incomingTraceparent = "00-" + existingTraceId + "-00f067aa0ba902b7-01";

        wireMock.stubFor(
                get(urlEqualTo("/orders"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"orders\":[]}")));

        webTestClient
                .get()
                .uri("/api/v1/trading/orders")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + createValidToken())
                .header(HeaderConstants.TRACEPARENT, incomingTraceparent)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();

        List<LoggedRequest> matchedRequests =
                wireMock.findAll(getRequestedFor(urlEqualTo("/orders")));
        assertThat(matchedRequests).hasSize(1);

        LoggedRequest matchedRequest = matchedRequests.get(0);
        assertThat(matchedRequest.header(HeaderConstants.TRACEPARENT).values())
                .as("traceparent header should not be duplicated")
                .hasSize(1);
        assertThat(matchedRequest.header(HeaderConstants.TRACEPARENT).firstValue())
                .contains(existingTraceId);
    }
}
