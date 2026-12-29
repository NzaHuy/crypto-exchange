package com.cryptoexchange.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.common.response.PaginationMeta;
import com.cryptoexchange.openapi.annotation.ApiError;
import com.cryptoexchange.openapi.annotation.PublicEndpoint;
import com.cryptoexchange.openapi.annotation.RateLimited;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

class ErrorAndRateLimitContractTest {

    @Test
    void registersSharedComponentsAndAppliesApiErrorAndRateLimitedContracts() {
        OpenApiTestSupport.contextRunner(ErrorAndRateLimitFixtureConfig.class)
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

                            // Shared schemas (no duplicate PaginationMeta)
                            JsonNode schemas = external.path("components").path("schemas");
                            assertThat(schemas.has("ApiErrorResponse")).isTrue();
                            assertThat(schemas.has("ValidationError")).isTrue();
                            assertThat(schemas.has("PaginationMeta")).isTrue();
                            assertThat(schemas.has("PaginationMeta1")).isFalse();

                            // Shared responses & headers
                            JsonNode responses = external.path("components").path("responses");
                            assertThat(responses.has("BadRequest")).isTrue();
                            assertThat(responses.has("Unauthorized")).isTrue();
                            assertThat(responses.has("TooManyRequests")).isTrue();
                            assertThat(responses.has("ServiceUnavailable")).isTrue();
                            assertThat(responses.has("InternalServerError")).isTrue();
                            assertThat(
                                            responses
                                                    .path("BadRequest")
                                                    .path("content")
                                                    .has("application/json"))
                                    .isTrue();

                            JsonNode headers = external.path("components").path("headers");
                            assertThat(headers.has("X-RateLimit-Limit")).isTrue();
                            assertThat(headers.has("X-RateLimit-Remaining")).isTrue();
                            assertThat(headers.has("X-RateLimit-Reset")).isTrue();
                            assertThat(headers.has("Retry-After")).isTrue();

                            // POST /orders: failClosed = true, merged 400 @ApiError, explicit 409,
                            // auto 401 & 500
                            JsonNode createOrder =
                                    external.path("paths")
                                            .path("/api/v1/trading/orders")
                                            .path("post");
                            JsonNode createResponses = createOrder.path("responses");

                            // 201 has X-RateLimit-* headers, NOT Retry-After
                            JsonNode createdHeaders = createResponses.path("201").path("headers");
                            assertThat(
                                            createdHeaders
                                                    .path("X-RateLimit-Limit")
                                                    .path("$ref")
                                                    .asText())
                                    .isEqualTo("#/components/headers/X-RateLimit-Limit");
                            assertThat(
                                            createdHeaders
                                                    .path("X-RateLimit-Remaining")
                                                    .path("$ref")
                                                    .asText())
                                    .isEqualTo("#/components/headers/X-RateLimit-Remaining");
                            assertThat(
                                            createdHeaders
                                                    .path("X-RateLimit-Reset")
                                                    .path("$ref")
                                                    .asText())
                                    .isEqualTo("#/components/headers/X-RateLimit-Reset");
                            assertThat(createdHeaders.has("Retry-After")).isFalse();

                            // Explicit merged 400 overrides generic BadRequest $ref
                            JsonNode badRequest400 = createResponses.path("400");
                            assertThat(badRequest400.has("$ref")).isFalse();
                            assertThat(badRequest400.path("description").asText())
                                    .contains("CIRCUIT_BREAKER_TRIGGERED")
                                    .contains("INVALID_PRICE_TICK_SIZE");
                            assertThat(badRequest400.path("x-error-codes"))
                                    .extracting(JsonNode::asText)
                                    .containsExactlyInAnyOrder(
                                            "CIRCUIT_BREAKER_TRIGGERED", "INVALID_PRICE_TICK_SIZE");
                            assertThat(
                                            badRequest400
                                                    .path("content")
                                                    .path("application/json")
                                                    .path("schema")
                                                    .path("$ref")
                                                    .asText())
                                    .isEqualTo("#/components/schemas/ApiErrorResponse");

                            // Class-level @ApiError(409) inherited
                            JsonNode conflict409 = createResponses.path("409");
                            assertThat(conflict409.path("x-error-codes"))
                                    .extracting(JsonNode::asText)
                                    .containsExactly("DUPLICATE_RESOURCE");

                            // Rate limit 429 + failClosed 503 + auto 401 & 500
                            assertThat(createResponses.path("401").path("$ref").asText())
                                    .isEqualTo("#/components/responses/Unauthorized");
                            assertThat(createResponses.path("429").path("$ref").asText())
                                    .isEqualTo("#/components/responses/TooManyRequests");
                            assertThat(createResponses.path("503").path("$ref").asText())
                                    .isEqualTo("#/components/responses/ServiceUnavailable");
                            assertThat(createResponses.path("500").path("$ref").asText())
                                    .isEqualTo("#/components/responses/InternalServerError");

                            // GET /orders: inherits class-level @RateLimited (failClosed = false ->
                            // 429, no 503)
                            JsonNode listOrders =
                                    external.path("paths")
                                            .path("/api/v1/trading/orders")
                                            .path("get")
                                            .path("responses");
                            assertThat(
                                            listOrders
                                                    .path("200")
                                                    .path("headers")
                                                    .has("X-RateLimit-Limit"))
                                    .isTrue();
                            assertThat(listOrders.path("400").path("$ref").asText())
                                    .isEqualTo("#/components/responses/BadRequest");
                            assertThat(listOrders.path("429").path("$ref").asText())
                                    .isEqualTo("#/components/responses/TooManyRequests");
                            assertThat(listOrders.has("503")).isFalse();

                            // GET /public-status: @RateLimited(enabled = false) + @PublicEndpoint +
                            // explicit @ApiError(401)
                            JsonNode publicStatus =
                                    external.path("paths")
                                            .path("/api/v1/trading/public-status")
                                            .path("get")
                                            .path("responses");
                            assertThat(publicStatus.path("200").has("headers")).isFalse();
                            assertThat(publicStatus.has("429")).isFalse();
                            assertThat(publicStatus.has("503")).isFalse();
                            assertThat(publicStatus.path("401").path("x-error-codes"))
                                    .extracting(JsonNode::asText)
                                    .containsExactly("INVALID_CREDENTIALS");

                            // GET /custom-429: explicit @ApiError(429) enriched with X-RateLimit-*
                            // +
                            // Retry-After
                            JsonNode custom429 =
                                    external.path("paths")
                                            .path("/api/v1/trading/custom-429")
                                            .path("get")
                                            .path("responses")
                                            .path("429");
                            assertThat(custom429.has("$ref")).isFalse();
                            assertThat(custom429.path("x-error-codes"))
                                    .extracting(JsonNode::asText)
                                    .containsExactly("RATE_LIMIT_EXCEEDED");
                            assertThat(
                                            custom429
                                                    .path("headers")
                                                    .path("X-RateLimit-Limit")
                                                    .path("$ref")
                                                    .asText())
                                    .isEqualTo("#/components/headers/X-RateLimit-Limit");
                            assertThat(
                                            custom429
                                                    .path("headers")
                                                    .path("Retry-After")
                                                    .path("$ref")
                                                    .asText())
                                    .isEqualTo("#/components/headers/Retry-After");

                            // Internal group: shared ApiErrorResponse, @ApiError, auto 400/500, NO
                            // 401/429/503
                            JsonNode internal =
                                    OpenApiTestSupport.fetchApiDocs(context, "internal");
                            assertThat(
                                            internal.path("components")
                                                    .path("schemas")
                                                    .has("ApiErrorResponse"))
                                    .isTrue();
                            assertThat(
                                            internal.path("components")
                                                    .path("responses")
                                                    .has("TooManyRequests"))
                                    .isFalse();
                            JsonNode internalOp =
                                    internal.path("paths")
                                            .path("/internal/v1/reserve")
                                            .path("post")
                                            .path("responses");
                            assertThat(internalOp.path("400").path("$ref").asText())
                                    .isEqualTo("#/components/responses/BadRequest");
                            assertThat(internalOp.path("404").path("x-error-codes"))
                                    .extracting(JsonNode::asText)
                                    .containsExactly("WALLET_NOT_FOUND");
                            assertThat(internalOp.path("500").path("$ref").asText())
                                    .isEqualTo("#/components/responses/InternalServerError");
                            assertThat(internalOp.has("401")).isFalse();
                            assertThat(internalOp.has("429")).isFalse();
                        });
    }

    @Test
    void failsFastWhenApiErrorCodeHttpStatusDisagreesWithDeclaredStatus() {
        OpenApiTestSupport.contextRunner(MismatchedErrorCodeFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Broken API",
                        "openapi.gateway-prefix=/api/v1/broken")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThatThrownBy(
                                            () ->
                                                    OpenApiTestSupport.fetchApiDocs(
                                                            context, "external"))
                                    .hasRootCauseInstanceOf(IllegalStateException.class)
                                    .hasRootCauseMessage(
                                            "ErrorCode INSUFFICIENT_BALANCE has HTTP status 400 but @ApiError declared status 404");
                        });
    }

    @Configuration
    static class ErrorAndRateLimitFixtureConfig {

        @RestController
        @RateLimited
        @ApiError(
                status = 409,
                codes = {ErrorCode.DUPLICATE_RESOURCE})
        static class OrderFixtureController {

            @PostMapping("/orders")
            @ResponseStatus(HttpStatus.CREATED)
            @RateLimited(failClosed = true)
            @ApiError(
                    status = 400,
                    description = "Price deviated beyond circuit breaker bounds",
                    codes = {ErrorCode.CIRCUIT_BREAKER_TRIGGERED})
            @ApiError(
                    status = 400,
                    description = "Price does not match tick size",
                    codes = {ErrorCode.INVALID_PRICE_TICK_SIZE})
            ResponseEntity<ApiResponse<String>> createOrder() {
                return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok("created"));
            }

            @GetMapping("/orders")
            ApiResponse<List<String>> listOrders() {
                return ApiResponse.ok(List.of("a"), new PaginationMeta("cursor-1", true));
            }

            @PublicEndpoint
            @RateLimited(enabled = false)
            @ApiError(
                    status = 401,
                    description = "Invalid credentials supplied",
                    codes = {ErrorCode.INVALID_CREDENTIALS})
            @GetMapping("/public-status")
            ApiResponse<String> publicStatus() {
                return ApiResponse.ok("ok");
            }

            @ApiError(
                    status = 429,
                    description = "Custom rate limit exceeded message",
                    codes = {ErrorCode.RATE_LIMIT_EXCEEDED})
            @GetMapping("/custom-429")
            ApiResponse<String> custom429() {
                return ApiResponse.ok("ok");
            }

            @PostMapping("/internal/v1/reserve")
            @ApiError(
                    status = 404,
                    codes = {ErrorCode.WALLET_NOT_FOUND})
            ApiResponse<String> reserve() {
                return ApiResponse.ok("reserved");
            }
        }
    }

    @Configuration
    static class MismatchedErrorCodeFixtureConfig {

        @RestController
        static class BrokenController {

            @GetMapping("/broken")
            @ApiError(
                    status = 404,
                    codes = {ErrorCode.INSUFFICIENT_BALANCE})
            ApiResponse<String> broken() {
                return ApiResponse.ok("never");
            }
        }
    }
}
