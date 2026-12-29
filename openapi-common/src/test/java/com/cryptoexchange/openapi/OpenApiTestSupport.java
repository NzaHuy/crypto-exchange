package com.cryptoexchange.openapi;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cryptoexchange.openapi.config.OpenApiAutoConfiguration;
import com.cryptoexchange.openapi.config.OpenApiDefaultsEnvironmentPostProcessor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocSecurityConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

final class OpenApiTestSupport {

    static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private OpenApiTestSupport() {}

    static WebApplicationContextRunner contextRunner(Class<?>... userConfigurations) {
        return new WebApplicationContextRunner()
                .withInitializer(
                        ctx ->
                                new OpenApiDefaultsEnvironmentPostProcessor()
                                        .postProcessEnvironment(
                                                ctx.getEnvironment(), new SpringApplication()))
                .withConfiguration(
                        AutoConfigurations.of(
                                JacksonAutoConfiguration.class,
                                HttpMessageConvertersAutoConfiguration.class,
                                WebMvcAutoConfiguration.class,
                                DispatcherServletAutoConfiguration.class,
                                SpringDocConfigProperties.class,
                                SpringDocConfiguration.class,
                                SpringDocSecurityConfiguration.class,
                                SpringDocWebMvcConfiguration.class,
                                MultipleOpenApiSupportConfiguration.class,
                                OpenApiAutoConfiguration.class))
                .withUserConfiguration(userConfigurations);
    }

    static JsonNode fetchApiDocs(WebApplicationContext context, String group) throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        String json =
                mockMvc.perform(get("/v3/api-docs/" + group))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return OBJECT_MAPPER.readTree(json);
    }
}
