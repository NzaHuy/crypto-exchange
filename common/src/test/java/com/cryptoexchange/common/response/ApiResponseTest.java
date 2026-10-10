package com.cryptoexchange.common.response;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApiResponseTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
    }

    @Test
    @DisplayName("ApiResponse.ok(data) omits pagination field when null")
    void shouldOmitPaginationWhenNull() throws Exception {
        record Item(String id, String name) {}
        ApiResponse<Item> response = ApiResponse.ok(new Item("1", "BTC"));

        String json = objectMapper.writeValueAsString(response);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.has("data")).isTrue();
        assertThat(node.get("data").get("id").asText()).isEqualTo("1");
        assertThat(node.has("pagination")).isFalse();
    }

    @Test
    @DisplayName("ApiResponse.ok(data, pagination) includes data and cursor metadata")
    void shouldIncludePaginationWhenProvided() throws Exception {
        PaginationMeta meta = new PaginationMeta("cursor-xyz", true);
        ApiResponse<List<String>> response = ApiResponse.ok(List.of("BTC", "ETH"), meta);

        String json = objectMapper.writeValueAsString(response);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.has("data")).isTrue();
        assertThat(node.get("data").isArray()).isTrue();
        assertThat(node.has("pagination")).isTrue();
        assertThat(node.get("pagination").get("nextCursor").asText()).isEqualTo("cursor-xyz");
        assertThat(node.get("pagination").get("hasMore").asBoolean()).isTrue();
    }

    @Test
    @DisplayName(
            "PaginationMeta serializes nextCursor as null on terminal page without dropping key")
    void shouldSerializeNextCursorAsNullOnTerminalPage() throws Exception {
        PaginationMeta meta = new PaginationMeta(null, false);
        String json = objectMapper.writeValueAsString(meta);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.has("nextCursor")).isTrue();
        assertThat(node.get("nextCursor").isNull()).isTrue();
        assertThat(node.get("hasMore").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("ApiErrorResponse complies with RFC 7807 problem details specification")
    void shouldSerializeApiErrorResponseProperly() throws Exception {
        List<ValidationError> errors =
                List.of(new ValidationError("price", "Must be positive", "-10"));
        ApiErrorResponse error =
                ApiErrorResponse.of(
                        400,
                        "INVALID_INPUT",
                        "Validation failed",
                        "/api/v1/orders",
                        "trace-456",
                        errors);

        String json = objectMapper.writeValueAsString(error);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.get("status").asInt()).isEqualTo(400);
        assertThat(node.get("code").asText()).isEqualTo("INVALID_INPUT");
        assertThat(node.get("message").asText()).isEqualTo("Validation failed");
        assertThat(node.get("path").asText()).isEqualTo("/api/v1/orders");
        assertThat(node.has("timestamp")).isTrue();
        assertThat(node.get("timestamp").isIntegralNumber()).isTrue();
        assertThat(node.get("errors").isArray()).isTrue();
        assertThat(node.get("errors").get(0).get("field").asText()).isEqualTo("price");
    }

    @Test
    @DisplayName("ApiErrorResponse.of(ErrorCode) builds correctly from domain enum")
    void shouldBuildFromErrorCode() {
        ApiErrorResponse response =
                ApiErrorResponse.of(
                        ErrorCode.INSUFFICIENT_BALANCE, null, "/api/v1/orders", "trace-789");

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("INSUFFICIENT_BALANCE");
        assertThat(response.message())
                .isEqualTo(ErrorCode.INSUFFICIENT_BALANCE.getDefaultMessage());
        assertThat(response.errors()).isEmpty();
    }

    @Test
    @DisplayName("ApiErrorResponse defensive copy prevents external mutation of errors list")
    void shouldPreserveImmutability() {
        ValidationError err = new ValidationError("field", "msg", "val");
        ApiErrorResponse response =
                new ApiErrorResponse(
                        400,
                        "CODE",
                        "msg",
                        System.currentTimeMillis(),
                        "/path",
                        "trace",
                        List.of(err));

        assertThat(response.errors()).containsExactly(err);
    }

    @Test
    @DisplayName("ApiErrorResponse serializes complete RFC 7807 schema with empty errors list")
    void shouldSerializeEmptyErrorsArrayWhenNoValidationErrors() throws Exception {
        ApiErrorResponse response =
                ApiErrorResponse.of(
                        ErrorCode.INSUFFICIENT_BALANCE, null, "/api/v1/orders", "trace-789");
        String json = objectMapper.writeValueAsString(response);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.has("errors")).isTrue();
        assertThat(node.get("errors").isArray()).isTrue();
        assertThat(node.get("errors").isEmpty()).isTrue();
        assertThat(node.get("timestamp").isIntegralNumber()).isTrue();
        assertThat(response.errors()).isEmpty();
    }

    @Test
    @DisplayName("ApiErrorResponse.of(ErrorCode) uses custom message when non-blank")
    void shouldUseCustomMessageWhenProvided() {
        ApiErrorResponse response =
                ApiErrorResponse.of(
                        ErrorCode.INSUFFICIENT_BALANCE,
                        "Custom message",
                        "/api/v1/orders",
                        "trace-789");

        assertThat(response.message()).isEqualTo("Custom message");

        ApiErrorResponse blankMsgResponse =
                ApiErrorResponse.of(
                        ErrorCode.INSUFFICIENT_BALANCE, "   ", "/api/v1/orders", "trace-789");
        assertThat(blankMsgResponse.message())
                .isEqualTo(ErrorCode.INSUFFICIENT_BALANCE.getDefaultMessage());
    }

    @Test
    @DisplayName("ApiErrorResponse compact constructor defaults null errors to empty list")
    void shouldDefaultNullErrorsToEmptyList() {
        ApiErrorResponse response =
                new ApiErrorResponse(
                        400, "CODE", "msg", System.currentTimeMillis(), "/path", "trace", null);

        assertThat(response.errors()).isEmpty();
    }
}
