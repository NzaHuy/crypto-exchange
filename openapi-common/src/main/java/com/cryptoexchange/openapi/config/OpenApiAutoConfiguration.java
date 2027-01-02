package com.cryptoexchange.openapi.config;

import com.cryptoexchange.openapi.customizer.ApiErrorOperationCustomizer;
import com.cryptoexchange.openapi.customizer.ApiSuccessOperationCustomizer;
import com.cryptoexchange.openapi.customizer.DefaultErrorResponsesOperationCustomizer;
import com.cryptoexchange.openapi.customizer.ExternalPathNormalizerOpenApiCustomizer;
import com.cryptoexchange.openapi.customizer.FixedPointAndValueObjectModelConverter;
import com.cryptoexchange.openapi.customizer.IdentityHeaderStripOperationCustomizer;
import com.cryptoexchange.openapi.customizer.OpenApiResourceNotFoundAdvice;
import com.cryptoexchange.openapi.customizer.PublicEndpointOperationCustomizer;
import com.cryptoexchange.openapi.customizer.RateLimitedOperationCustomizer;
import com.cryptoexchange.openapi.customizer.SharedComponentsOpenApiCustomizer;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import java.util.ArrayList;
import java.util.List;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        before = {SpringDocConfiguration.class, MultipleOpenApiSupportConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
@EnableConfigurationProperties(OpenApiProperties.class)
public class OpenApiAutoConfiguration {

    @Bean
    public FixedPointAndValueObjectModelConverter fixedPointAndValueObjectModelConverter() {
        return new FixedPointAndValueObjectModelConverter();
    }

    @Bean
    public OpenApiResourceNotFoundAdvice openApiResourceNotFoundAdvice() {
        return new OpenApiResourceNotFoundAdvice();
    }

    @Bean
    public GroupedOpenApi externalOpenApi(OpenApiProperties properties) {
        boolean bearerAuthEnabled = properties.security().bearerAuthEnabled();
        ExternalPathNormalizerOpenApiCustomizer pathNormalizer =
                new ExternalPathNormalizerOpenApiCustomizer(properties.gatewayPrefix());
        IdentityHeaderStripOperationCustomizer identityHeaderStripper =
                new IdentityHeaderStripOperationCustomizer();
        PublicEndpointOperationCustomizer publicEndpointCustomizer =
                new PublicEndpointOperationCustomizer(bearerAuthEnabled);
        ApiSuccessOperationCustomizer apiSuccessCustomizer = new ApiSuccessOperationCustomizer();
        ApiErrorOperationCustomizer apiErrorCustomizer = new ApiErrorOperationCustomizer();
        RateLimitedOperationCustomizer rateLimitedCustomizer = new RateLimitedOperationCustomizer();
        DefaultErrorResponsesOperationCustomizer defaultErrorsCustomizer =
                new DefaultErrorResponsesOperationCustomizer(bearerAuthEnabled);
        SharedComponentsOpenApiCustomizer sharedComponentsCustomizer =
                SharedComponentsOpenApiCustomizer.forExternal(bearerAuthEnabled);
        return GroupedOpenApi.builder()
                .group("external")
                .pathsToExclude("/internal/**", "/error", "/actuator/**")
                .addOperationCustomizer(identityHeaderStripper)
                .addOperationCustomizer(publicEndpointCustomizer)
                .addOperationCustomizer(apiSuccessCustomizer)
                .addOperationCustomizer(apiErrorCustomizer)
                .addOperationCustomizer(rateLimitedCustomizer)
                .addOperationCustomizer(defaultErrorsCustomizer)
                .addOpenApiCustomizer(
                        openApi -> {
                            openApi.setInfo(
                                    new Info()
                                            .title(properties.title())
                                            .description(properties.description())
                                            .version(properties.version()));
                            openApi.setServers(
                                    new ArrayList<>(
                                            properties.servers().stream()
                                                    .map(
                                                            s ->
                                                                    new Server()
                                                                            .url(s.url())
                                                                            .description(
                                                                                    s
                                                                                            .description()))
                                                    .toList()));
                        })
                .addOpenApiCustomizer(sharedComponentsCustomizer)
                .addOpenApiCustomizer(pathNormalizer)
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "openapi.internal.enabled", havingValue = "true")
    public GroupedOpenApi internalOpenApi(OpenApiProperties properties) {
        IdentityHeaderStripOperationCustomizer identityHeaderStripper =
                new IdentityHeaderStripOperationCustomizer();
        ApiSuccessOperationCustomizer apiSuccessCustomizer = new ApiSuccessOperationCustomizer();
        ApiErrorOperationCustomizer apiErrorCustomizer = new ApiErrorOperationCustomizer();
        DefaultErrorResponsesOperationCustomizer defaultErrorsCustomizer =
                new DefaultErrorResponsesOperationCustomizer(false);
        SharedComponentsOpenApiCustomizer sharedComponentsCustomizer =
                SharedComponentsOpenApiCustomizer.forInternal();
        return GroupedOpenApi.builder()
                .group("internal")
                .pathsToMatch("/internal/**")
                .addOperationCustomizer(identityHeaderStripper)
                .addOperationCustomizer(apiSuccessCustomizer)
                .addOperationCustomizer(apiErrorCustomizer)
                .addOperationCustomizer(defaultErrorsCustomizer)
                .addOpenApiCustomizer(
                        openApi -> {
                            openApi.setInfo(
                                    new Info()
                                            .title(properties.title() + " (Internal)")
                                            .description(properties.description())
                                            .version(properties.version()));
                            openApi.setServers(
                                    new ArrayList<>(
                                            List.of(
                                                    new Server()
                                                            .url("/")
                                                            .description(
                                                                    "Internal service endpoint"))));
                        })
                .addOpenApiCustomizer(sharedComponentsCustomizer)
                .build();
    }
}
