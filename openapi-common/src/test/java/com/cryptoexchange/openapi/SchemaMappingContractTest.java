package com.cryptoexchange.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Asset;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

class SchemaMappingContractTest {

    @Test
    void mapsStringFormattedBigDecimalAndCommonValueObjectsToStringSchemas() {
        OpenApiTestSupport.contextRunner(SchemaMappingFixtureConfig.class)
                .withPropertyValues(
                        "springdoc.api-docs.enabled=true",
                        "openapi.title=Schema Service API",
                        "openapi.gateway-prefix=/api/v1/schema")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            JsonNode root = OpenApiTestSupport.fetchApiDocs(context, "external");
                            JsonNode dtoSchema =
                                    root.path("components").path("schemas").path("SampleOrderDto");
                            JsonNode props = dtoSchema.path("properties");

                            // @JsonFormat(shape = STRING) BigDecimal -> type: string, no format,
                            // preserves example
                            JsonNode price = props.path("price");
                            assertThat(price.path("type").asText()).isEqualTo("string");
                            assertThat(price.has("format")).isFalse();
                            assertThat(price.path("example").isTextual()).isTrue();
                            assertThat(price.path("example").asText()).isEqualTo("65432.50");

                            // Plain BigDecimal without @JsonFormat -> stays type: number
                            JsonNode rawNumber = props.path("rawNumber");
                            assertThat(rawNumber.path("type").asText()).isEqualTo("number");

                            // Common @JsonValue value objects -> type: string with canonical
                            // examples
                            JsonNode symbol = props.path("symbol");
                            assertThat(symbol.path("type").asText()).isEqualTo("string");
                            assertThat(symbol.path("example").asText()).isEqualTo("BTC_USDT");

                            JsonNode asset = props.path("asset");
                            assertThat(asset.path("type").asText()).isEqualTo("string");
                            assertThat(asset.path("example").asText()).isEqualTo("BTC");

                            JsonNode interval = props.path("interval");
                            assertThat(interval.path("type").asText()).isEqualTo("string");
                            assertThat(interval.path("example").asText()).isEqualTo("1m");
                            assertThat(interval.path("enum"))
                                    .extracting(JsonNode::asText)
                                    .containsExactly("1m", "5m", "15m", "1h", "4h", "1d");
                        });
    }

    @Configuration
    static class SchemaMappingFixtureConfig {

        @RestController
        static class SchemaFixtureController {

            @PostMapping("/sample")
            ApiResponse<SampleOrderDto> createSample(@RequestBody SampleOrderDto request) {
                return ApiResponse.ok(request);
            }
        }
    }

    record SampleOrderDto(
            @Schema(example = "65432.50") @JsonFormat(shape = JsonFormat.Shape.STRING)
                    BigDecimal price,
            BigDecimal rawNumber,
            Symbol symbol,
            Asset asset,
            CandleInterval interval) {}
}
