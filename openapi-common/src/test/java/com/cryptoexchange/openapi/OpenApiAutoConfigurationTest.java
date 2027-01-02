package com.cryptoexchange.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.openapi.config.OpenApiAutoConfiguration;
import com.cryptoexchange.openapi.config.OpenApiDefaultsEnvironmentPostProcessor;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

class OpenApiAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner =
            OpenApiTestSupport.contextRunner(MinimalFixtureConfig.class);

    @Test
    void defaultsToFailClosedWhenApiDocsEnabledNotSet() {
        StandardEnvironment env = new StandardEnvironment();
        new OpenApiDefaultsEnvironmentPostProcessor()
                .postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
        assertThat(env.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");

        contextRunner.run(
                context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(OpenApiAutoConfiguration.class);
                    MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
                    mockMvc.perform(get("/v3/api-docs/external")).andExpect(status().isNotFound());
                    mockMvc.perform(get("/v3/api-docs/internal")).andExpect(status().isNotFound());
                });
    }

    @Test
    void enablesDocsWhenApiDocsEnabledEnvironmentVariableIsTrue() {
        contextRunner
                .withPropertyValues(
                        "API_DOCS_ENABLED=true",
                        "openapi.title=Env Enabled API",
                        "openapi.gateway-prefix=/api/v1/sample",
                        "openapi.servers[0].url=https://api.example.com",
                        "openapi.servers[0].description=Custom Gateway")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "external");
                            assertThat(root.path("servers")).hasSize(1);
                            assertThat(root.path("servers").get(0).path("url").asText())
                                    .isEqualTo("https://api.example.com");
                            assertThat(root.path("servers").get(0).path("description").asText())
                                    .isEqualTo("Custom Gateway");
                        });
    }

    @Test
    void failsFastWhenEnabledWithoutValidGatewayPrefix() {
        contextRunner
                .withPropertyValues("springdoc.api-docs.enabled=true")
                .run(context -> assertThat(context).hasFailed());

        contextRunner
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true", "openapi.gateway-prefix=api/v1/sample")
                .run(context -> assertThat(context).hasFailed());

        contextRunner
                .withPropertyValues("springdoc.api-docs.enabled=true", "openapi.gateway-prefix=/")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void exposesExternalSpecAndOmitsInternalGroupByDefault() {
        contextRunner
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Sample Service API",
                        "openapi.description=Sample service description",
                        "openapi.version=1.0.0",
                        "openapi.gateway-prefix=/api/v1/sample")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "external");
                            assertThat(root.path("info").path("title").asText())
                                    .isEqualTo("Sample Service API");
                            assertThat(root.path("servers")).hasSize(2);
                            assertThat(root.path("servers").get(0).path("url").asText())
                                    .isEqualTo("/");
                            assertThat(root.path("servers").get(1).path("url").asText())
                                    .isEqualTo("http://localhost:8080");
                            assertThat(root.path("paths").has("/internal/v1/reserve")).isFalse();
                            assertThat(root.path("paths").has("/api/v1/sample/ping")).isTrue();

                            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
                            mockMvc.perform(get("/v3/api-docs/internal"))
                                    .andExpect(status().isNotFound());
                        });
    }

    @Test
    void exposesInternalGroupWhenOptedIn() {
        contextRunner
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Wallet Service API",
                        "openapi.gateway-prefix=/api/v1/wallet",
                        "openapi.internal.enabled=true")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "internal");
                            assertThat(root.path("servers")).hasSize(1);
                            assertThat(root.path("servers").get(0).path("url").asText())
                                    .isEqualTo("/");
                            assertThat(root.path("paths").has("/internal/v1/reserve")).isTrue();
                            assertThat(root.path("paths").has("/api/v1/wallet/ping")).isFalse();
                            assertThat(
                                            root.path("components")
                                                    .path("securitySchemes")
                                                    .has("BearerAuth"))
                                    .isFalse();
                            assertThat(root.has("security")).isFalse();
                        });
    }

    @Test
    void returns404ForMissingGroupEvenWithCatchAllControllerAdvice() {
        OpenApiTestSupport.contextRunner(
                        MinimalFixtureConfig.class, CatchAllAdviceFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Sample Service API",
                        "openapi.gateway-prefix=/api/v1/sample")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
                            mockMvc.perform(get("/v3/api-docs/internal"))
                                    .andExpect(status().isNotFound());
                        });
    }

    @Configuration
    static class CatchAllAdviceFixtureConfig {

        @RestControllerAdvice
        static class CatchAllExceptionHandler {

            @ExceptionHandler(Exception.class)
            ResponseEntity<String> handleAny(Exception ex) {
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("500");
            }
        }
    }

    @Configuration
    static class MinimalFixtureConfig {

        @RestController
        static class SampleController {

            @GetMapping("/ping")
            ApiResponse<String> ping() {
                return ApiResponse.ok("pong");
            }

            @PostMapping("/internal/v1/reserve")
            ApiResponse<String> reserve() {
                return ApiResponse.ok("reserved");
            }
        }
    }
}
