package com.cryptoexchange.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.cloud.gateway.routes[0].id=downstream-test-service",
            "spring.cloud.gateway.routes[0].uri=http://localhost:${wiremock.server.port}",
            "spring.cloud.gateway.routes[0].predicates[0]=Path=/api/v1/test/**",
            "management.tracing.sampling.probability=1.0"
        })
class TracePropagationIT {

    @RegisterExtension
    static WireMockExtension wireMock =
            WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    @Autowired private WebTestClient webTestClient;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("wiremock.server.port", () -> wireMock.getPort());
    }

    @Test
    @DisplayName("Gateway should inject W3C traceparent header when none is provided in request")
    void shouldInjectTraceparentHeaderWhenNoneProvided() {
        wireMock.stubFor(
                get(urlEqualTo("/api/v1/test/ping"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"status\":\"ok\"}")));

        webTestClient
                .get()
                .uri("/api/v1/test/ping")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("ok");

        wireMock.verify(
                getRequestedFor(urlEqualTo("/api/v1/test/ping"))
                        .withHeader(
                                "traceparent",
                                matching("^00-[a-f0-9]{32}-[a-f0-9]{16}-[a-f0-9]{2}$")));
    }

    @Test
    @DisplayName("Gateway should preserve and propagate existing W3C traceparent traceId")
    void shouldPropagateExistingTraceparentTraceId() {
        String existingTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String incomingTraceparent = "00-" + existingTraceId + "-00f067aa0ba902b7-01";

        wireMock.stubFor(
                get(urlEqualTo("/api/v1/test/orders"))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"orders\":[]}")));

        webTestClient
                .get()
                .uri("/api/v1/test/orders")
                .header("traceparent", incomingTraceparent)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();

        var matchedRequests = wireMock.findAll(getRequestedFor(urlEqualTo("/api/v1/test/orders")));
        org.junit.jupiter.api.Assertions.assertEquals(1, matchedRequests.size());
        org.junit.jupiter.api.Assertions.assertEquals(
                1,
                matchedRequests.get(0).header("traceparent").values().size(),
                "traceparent header should not be duplicated");
        org.junit.jupiter.api.Assertions.assertTrue(
                matchedRequests
                        .get(0)
                        .header("traceparent")
                        .firstValue()
                        .contains(existingTraceId));
    }
}
