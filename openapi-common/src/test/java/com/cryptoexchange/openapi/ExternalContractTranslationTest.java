package com.cryptoexchange.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.response.ApiResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

class ExternalContractTranslationTest {

    @Test
    void mergesDualMappedAndStrippedOnlyRoutesByHttpMethodWithCleanOperationIdsAndSortedPaths() {
        OpenApiTestSupport.contextRunner(PathAndHeaderFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Trading Service API",
                        "openapi.gateway-prefix=/api/v1/trading/")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "external");
                            JsonNode paths = root.path("paths");

                            List<String> pathKeys = new ArrayList<>();
                            paths.fieldNames().forEachRemaining(pathKeys::add);

                            assertThat(pathKeys)
                                    .containsExactly(
                                            "/api/v1/trading",
                                            "/api/v1/trading/orders",
                                            "/api/v1/trading/orders/{orderId}",
                                            "/api/v1/trading/pairs");

                            // /orders had POST (dual-mapped) AND GET (stripped-only): both must
                            // survive
                            JsonNode ordersPath = paths.path("/api/v1/trading/orders");
                            assertThat(ordersPath.has("post")).isTrue();
                            assertThat(ordersPath.has("get")).isTrue();
                            assertThat(ordersPath.path("post").path("operationId").asText())
                                    .isEqualTo("createOrder");
                            assertThat(ordersPath.path("get").path("operationId").asText())
                                    .isEqualTo("listOrders");

                            // /orders/{orderId} had DELETE (dual-mapped) AND GET (stripped-only)
                            JsonNode singleOrderPath =
                                    paths.path("/api/v1/trading/orders/{orderId}");
                            assertThat(singleOrderPath.has("delete")).isTrue();
                            assertThat(singleOrderPath.has("get")).isTrue();
                            assertThat(singleOrderPath.path("delete").path("operationId").asText())
                                    .isEqualTo("cancelOrder");
                        });
    }

    @Test
    void stripsInternalIdentityHeadersWhilePreservingLegitimateHeaders() {
        OpenApiTestSupport.contextRunner(PathAndHeaderFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Trading Service API",
                        "openapi.gateway-prefix=/api/v1/trading",
                        "openapi.internal.enabled=true")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode external =
                                    OpenApiTestSupport.fetchApiDocs(context, "external");
                            JsonNode createParams =
                                    external.path("paths")
                                            .path("/api/v1/trading/orders")
                                            .path("post")
                                            .path("parameters");

                            List<String> headerNames = new ArrayList<>();
                            for (JsonNode param : createParams) {
                                if ("header".equals(param.path("in").asText())) {
                                    headerNames.add(param.path("name").asText());
                                }
                            }
                            assertThat(headerNames).containsExactly("Idempotency-Key");

                            JsonNode internal =
                                    OpenApiTestSupport.fetchApiDocs(context, "internal");
                            JsonNode internalParams =
                                    internal.path("paths")
                                            .path("/internal/v1/check")
                                            .path("post")
                                            .path("parameters");
                            assertThat(internalParams.isMissingNode() || internalParams.isEmpty())
                                    .isTrue();
                        });
    }

    @Configuration
    static class PathAndHeaderFixtureConfig {

        @RestController
        static class DualMappedOrderController {

            @PostMapping({"/api/v1/trading/orders", "/orders"})
            ApiResponse<String> createOrder(
                    @AuthenticationPrincipal UUID principalUserId,
                    @RequestHeader("X-User-Id") String legacyUserId,
                    @RequestHeader("X-User-Role") String legacyRole,
                    @RequestHeader(value = "Idempotency-Key", required = false)
                            String idempotencyKey) {
                return ApiResponse.ok("created");
            }

            @DeleteMapping({"/api/v1/trading/orders/{orderId}", "/orders/{orderId}"})
            ApiResponse<String> cancelOrder(@PathVariable UUID orderId) {
                return ApiResponse.ok("cancelled");
            }
        }

        @RestController
        static class StrippedOnlyController {

            @GetMapping("/")
            ApiResponse<String> root() {
                return ApiResponse.ok("root");
            }

            @GetMapping("/orders")
            ApiResponse<String> listOrders(@AuthenticationPrincipal UUID userId) {
                return ApiResponse.ok("list");
            }

            @GetMapping("/orders/{orderId}")
            ApiResponse<String> getOrder(@PathVariable UUID orderId) {
                return ApiResponse.ok("single");
            }

            @GetMapping("/pairs")
            ApiResponse<String> listPairs() {
                return ApiResponse.ok("pairs");
            }

            @PostMapping("/internal/v1/check")
            ApiResponse<String> internalCheck(@RequestHeader("X-User-Id") String leakedHeader) {
                return ApiResponse.ok("ok");
            }
        }
    }
}
