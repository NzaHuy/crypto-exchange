package com.cryptoexchange.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.openapi.annotation.PublicEndpoint;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

class SecurityContractTest {

    @Test
    void appliesFailClosedBearerAuthByDefaultAndSupportsMethodAndClassPublicOptOut() {
        OpenApiTestSupport.contextRunner(SecurityFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Auth Service API",
                        "openapi.gateway-prefix=/api/v1/auth")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "external");

                            JsonNode bearerScheme =
                                    root.path("components")
                                            .path("securitySchemes")
                                            .path("BearerAuth");
                            assertThat(bearerScheme.path("type").asText()).isEqualTo("http");
                            assertThat(bearerScheme.path("scheme").asText()).isEqualTo("bearer");
                            assertThat(bearerScheme.path("bearerFormat").asText()).isEqualTo("JWT");

                            assertThat(root.path("security")).hasSize(1);
                            assertThat(root.path("security").get(0).has("BearerAuth")).isTrue();

                            // Authenticated endpoint without @AuthenticationPrincipal (like logout)
                            JsonNode logoutOp =
                                    root.path("paths").path("/api/v1/auth/logout").path("post");
                            assertThat(logoutOp.has("security")).isFalse();
                            assertThat(logoutOp.path("responses").path("401").path("$ref").asText())
                                    .isEqualTo("#/components/responses/Unauthorized");

                            // Method-level @PublicEndpoint
                            JsonNode loginOp =
                                    root.path("paths").path("/api/v1/auth/login").path("post");
                            assertThat(loginOp.has("security")).isTrue();
                            assertThat(loginOp.path("security")).isEmpty();
                            assertThat(loginOp.path("responses").has("401")).isFalse();

                            // Class-level @PublicEndpoint
                            JsonNode publicInfoOp =
                                    root.path("paths").path("/api/v1/auth/public-info").path("get");
                            assertThat(publicInfoOp.has("security")).isTrue();
                            assertThat(publicInfoOp.path("security")).isEmpty();
                            assertThat(publicInfoOp.path("responses").has("401")).isFalse();
                        });
    }

    @Test
    void omitsBearerAuthAndUnauthorizedWhenGlobalSecurityDisabled() {
        OpenApiTestSupport.contextRunner(SecurityFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Market Data Service API",
                        "openapi.gateway-prefix=/api/v1/market",
                        "openapi.security.bearer-auth-enabled=false")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "external");

                            assertThat(
                                            root.path("components")
                                                    .path("securitySchemes")
                                                    .has("BearerAuth"))
                                    .isFalse();
                            assertThat(root.has("security")).isFalse();

                            JsonNode loginOp =
                                    root.path("paths").path("/api/v1/market/login").path("post");
                            assertThat(loginOp.has("security")).isFalse();
                            assertThat(loginOp.path("responses").has("401")).isFalse();

                            JsonNode logoutOp =
                                    root.path("paths").path("/api/v1/market/logout").path("post");
                            assertThat(logoutOp.has("security")).isFalse();
                            assertThat(logoutOp.path("responses").has("401")).isFalse();
                        });
    }

    @Configuration
    static class SecurityFixtureConfig {

        @RestController
        static class MixedAuthController {

            @PostMapping("/logout")
            ApiResponse<String> logout() {
                return ApiResponse.ok("ok");
            }

            @PublicEndpoint
            @PostMapping("/login")
            ApiResponse<String> login() {
                return ApiResponse.ok("token");
            }
        }

        @RestController
        @PublicEndpoint
        static class PublicOnlyController {

            @GetMapping("/public-info")
            ApiResponse<String> publicInfo() {
                return ApiResponse.ok("info");
            }
        }
    }
}
