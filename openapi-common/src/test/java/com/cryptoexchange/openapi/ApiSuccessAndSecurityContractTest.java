package com.cryptoexchange.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.openapi.annotation.ApiSuccess;
import com.cryptoexchange.openapi.annotation.PaginationParameters;
import com.cryptoexchange.openapi.annotation.RateLimited;
import com.cryptoexchange.openapi.config.OpenApiAutoConfiguration;
import com.cryptoexchange.openapi.config.OpenApiSecurityAutoConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

class ApiSuccessAndSecurityContractTest {

    @Test
    void clonesInferredSchemaForMultiStatusApiSuccessAndAttachesRateLimitHeaders() {
        OpenApiTestSupport.contextRunner(ApiSuccessFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Wallet Service API",
                        "openapi.gateway-prefix=/api/v1/wallet")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode external =
                                    OpenApiTestSupport.fetchApiDocs(context, "external");

                            JsonNode responses =
                                    external.path("paths")
                                            .path("/api/v1/wallet/deposit")
                                            .path("post")
                                            .path("responses");

                            // 201 declared with custom description and cloned schema + rate-limit
                            // headers
                            JsonNode created = responses.path("201");
                            assertThat(created.path("description").asText())
                                    .isEqualTo("Fresh deposit created");
                            assertThat(created.path("content").has("*/*")).isTrue();
                            assertThat(created.path("headers").has("X-RateLimit-Limit")).isTrue();
                            assertThat(created.path("headers").has("X-RateLimit-Remaining"))
                                    .isTrue();
                            assertThat(created.path("headers").has("X-RateLimit-Reset")).isTrue();

                            // 200 declared with blank description -> HTTP reason phrase
                            JsonNode ok = responses.path("200");
                            assertThat(ok.path("description").asText()).isEqualTo("OK");
                            assertThat(ok.path("headers").has("X-RateLimit-Limit")).isTrue();

                            // MultiValueMap hidden + shared PaginationParameters metadata
                            JsonNode params =
                                    external.path("paths")
                                            .path("/api/v1/wallet/transactions")
                                            .path("get")
                                            .path("parameters");
                            assertThat(params).hasSize(2);
                            assertThat(params.get(0).path("name").asText())
                                    .isEqualTo(PaginationParameters.CURSOR_NAME);
                            assertThat(params.get(0).path("description").asText())
                                    .isEqualTo(PaginationParameters.CURSOR_DESCRIPTION);
                            assertThat(params.get(1).path("name").asText())
                                    .isEqualTo(PaginationParameters.LIMIT_NAME);
                            assertThat(params.get(1).path("description").asText())
                                    .isEqualTo(PaginationParameters.LIMIT_DESCRIPTION);
                        });
    }

    @Test
    void failsFastWhenApiSuccessDeclaresNon2xxStatus() {
        OpenApiTestSupport.contextRunner(InvalidApiSuccessFixtureConfig.class)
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
                                            "@ApiSuccess requires a 2xx HTTP status but declared 400");
                        });
    }

    @Test
    void permitsApiDocsViaHighestPrecedenceChainWhenEnabledAndAbsentWhenDisabled() {
        WebApplicationContextRunner runner =
                new WebApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(
                                        JacksonAutoConfiguration.class,
                                        WebMvcAutoConfiguration.class,
                                        DispatcherServletAutoConfiguration.class,
                                        SecurityAutoConfiguration.class,
                                        OpenApiAutoConfiguration.class,
                                        OpenApiSecurityAutoConfiguration.class,
                                        SpringDocConfiguration.class,
                                        SpringDocWebMvcConfiguration.class,
                                        MultipleOpenApiSupportConfiguration.class,
                                        SpringDocConfigProperties.class))
                        .withUserConfiguration(
                                SecuredServiceFixtureConfig.class, ApiSuccessFixtureConfig.class)
                        .withPropertyValues(
                                "openapi.title=Secured API",
                                "openapi.gateway-prefix=/api/v1/wallet");

        // Disabled (fail-closed): OpenApiSecurityAutoConfiguration absent, /v3/api-docs/** blocked
        runner.run(
                context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(OpenApiSecurityAutoConfiguration.class);
                    MockMvc mockMvc =
                            MockMvcBuilders.webAppContextSetup(context)
                                    .apply(springSecurity())
                                    .build();
                    mockMvc.perform(get("/v3/api-docs/external")).andExpect(status().isForbidden());
                    mockMvc.perform(get("/deposit")).andExpect(status().isForbidden());
                });

        // Enabled: OpenApiSecurityAutoConfiguration permits /v3/api-docs/** while /deposit stays
        // protected
        runner.withPropertyValues("springdoc.api-docs.enabled=true")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context)
                                    .hasSingleBean(OpenApiSecurityAutoConfiguration.class);
                            MockMvc mockMvc =
                                    MockMvcBuilders.webAppContextSetup(context)
                                            .apply(springSecurity())
                                            .build();
                            mockMvc.perform(get("/v3/api-docs/external"))
                                    .andExpect(status().isOk());
                            mockMvc.perform(get("/transactions")).andExpect(status().isForbidden());
                        });
    }

    @Configuration
    static class ApiSuccessFixtureConfig {

        @RestController
        static class WalletFixtureController {

            @PostMapping("/deposit")
            @RateLimited
            @ApiSuccess(status = 201, description = "Fresh deposit created")
            @ApiSuccess(status = 200)
            ResponseEntity<ApiResponse<String>> deposit() {
                return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok("deposited"));
            }

            @GetMapping("/transactions")
            @Parameters({
                @Parameter(
                        name = PaginationParameters.CURSOR_NAME,
                        in = ParameterIn.QUERY,
                        description = PaginationParameters.CURSOR_DESCRIPTION,
                        example = PaginationParameters.CURSOR_EXAMPLE),
                @Parameter(
                        name = PaginationParameters.LIMIT_NAME,
                        in = ParameterIn.QUERY,
                        description = PaginationParameters.LIMIT_DESCRIPTION,
                        example = PaginationParameters.LIMIT_EXAMPLE)
            })
            ApiResponse<String> transactions(
                    @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> params) {
                return ApiResponse.ok("ok");
            }
        }
    }

    @Configuration
    static class InvalidApiSuccessFixtureConfig {

        @RestController
        static class BrokenSuccessController {

            @PostMapping("/broken")
            @ApiSuccess(status = 400, description = "Invalid status")
            ApiResponse<String> broken() {
                return ApiResponse.ok("never");
            }
        }
    }

    @Configuration
    static class SecuredServiceFixtureConfig {

        @Bean
        @Order(1)
        SecurityFilterChain serviceSecurityFilterChain(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated()).build();
        }
    }
}
