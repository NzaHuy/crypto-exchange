package com.cryptoexchange.common.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BalanceReservationDtoTest {

    private final ObjectMapper objectMapper =
            new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    @DisplayName("ReserveBalanceRequest and Response serialize BigDecimal amounts as strings")
    void shouldSerializeReserveBalanceDtos() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        ReserveBalanceRequest request =
                new ReserveBalanceRequest(userId, orderId, "USDT", new BigDecimal("1000.50000000"));

        String reqJson = objectMapper.writeValueAsString(request);
        JsonNode reqNode = objectMapper.readTree(reqJson);
        assertThat(reqNode.get("amount").isTextual()).isTrue();
        assertThat(reqNode.get("amount").asText()).isEqualTo("1000.50000000");

        ReserveBalanceRequest deserializedReq =
                objectMapper.readValue(reqJson, ReserveBalanceRequest.class);
        assertThat(deserializedReq).isEqualTo(request);

        ReserveBalanceResponse response =
                new ReserveBalanceResponse(
                        userId,
                        orderId,
                        "USDT",
                        new BigDecimal("1000.50000000"),
                        new BigDecimal("8999.50000000"));

        String respJson = objectMapper.writeValueAsString(response);
        JsonNode respNode = objectMapper.readTree(respJson);
        assertThat(respNode.get("reservedAmount").isTextual()).isTrue();
        assertThat(respNode.get("reservedAmount").asText()).isEqualTo("1000.50000000");
        assertThat(respNode.get("availableBalance").isTextual()).isTrue();
        assertThat(respNode.get("availableBalance").asText()).isEqualTo("8999.50000000");

        ReserveBalanceResponse deserializedResp =
                objectMapper.readValue(respJson, ReserveBalanceResponse.class);
        assertThat(deserializedResp).isEqualTo(response);
    }

    @Test
    @DisplayName("ReleaseBalanceRequest and Response serialize BigDecimal amounts as strings")
    void shouldSerializeReleaseBalanceDtos() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        ReleaseBalanceRequest request =
                new ReleaseBalanceRequest(userId, orderId, "BTC", new BigDecimal("0.75000000"));

        String reqJson = objectMapper.writeValueAsString(request);
        JsonNode reqNode = objectMapper.readTree(reqJson);
        assertThat(reqNode.get("amount").isTextual()).isTrue();
        assertThat(reqNode.get("amount").asText()).isEqualTo("0.75000000");

        ReleaseBalanceRequest deserializedReq =
                objectMapper.readValue(reqJson, ReleaseBalanceRequest.class);
        assertThat(deserializedReq).isEqualTo(request);

        ReleaseBalanceResponse response =
                new ReleaseBalanceResponse(
                        userId,
                        orderId,
                        "BTC",
                        new BigDecimal("0.75000000"),
                        new BigDecimal("2.25000000"));

        String respJson = objectMapper.writeValueAsString(response);
        JsonNode respNode = objectMapper.readTree(respJson);
        assertThat(respNode.get("releasedAmount").isTextual()).isTrue();
        assertThat(respNode.get("releasedAmount").asText()).isEqualTo("0.75000000");
        assertThat(respNode.get("availableBalance").isTextual()).isTrue();
        assertThat(respNode.get("availableBalance").asText()).isEqualTo("2.25000000");

        ReleaseBalanceResponse deserializedResp =
                objectMapper.readValue(respJson, ReleaseBalanceResponse.class);
        assertThat(deserializedResp).isEqualTo(response);
    }

    @Test
    @DisplayName("ReserveBalanceRequest deserialization rejects malformed JSON strings")
    void shouldRejectMalformedJson() {
        String malformedJson = "{ \"amount\": ";
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> objectMapper.readValue(malformedJson, ReserveBalanceRequest.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonParseException.class);

        String invalidUuidJson =
                "{ \"userId\": \"not-a-uuid\", \"orderId\": \""
                        + UUID.randomUUID()
                        + "\", \"asset\": \"USDT\", \"amount\": \"100\" }";
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> objectMapper.readValue(invalidUuidJson, ReserveBalanceRequest.class))
                .isInstanceOf(com.fasterxml.jackson.databind.exc.InvalidFormatException.class);
    }

    @Test
    @DisplayName("DTOs reject null fields and invalid amounts in compact constructors")
    void shouldEnforceDtoConstructorInvariants() {
        UUID userId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        // ReserveBalanceRequest
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ReserveBalanceRequest(null, orderId, "USDT", BigDecimal.ONE))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                new ReserveBalanceRequest(
                                        userId, orderId, "USDT", new BigDecimal("-1.0")))
                .isInstanceOf(IllegalArgumentException.class);

        // ReleaseBalanceRequest
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ReleaseBalanceRequest(null, orderId, "USDT", BigDecimal.ONE))
                .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                new ReleaseBalanceRequest(
                                        userId, orderId, "USDT", new BigDecimal("-1.0")))
                .isInstanceOf(IllegalArgumentException.class);

        // ReserveBalanceResponse
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                new ReserveBalanceResponse(
                                        userId,
                                        orderId,
                                        "USDT",
                                        new BigDecimal("-1.0"),
                                        BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);

        // ReleaseBalanceResponse
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                new ReleaseBalanceResponse(
                                        userId,
                                        orderId,
                                        "USDT",
                                        BigDecimal.ONE,
                                        new BigDecimal("-1.0")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
