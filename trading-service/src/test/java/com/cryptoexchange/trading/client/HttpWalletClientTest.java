package com.cryptoexchange.trading.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.cryptoexchange.common.dto.ReleaseBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceRequest;
import com.cryptoexchange.common.dto.ReserveBalanceResponse;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.exception.DuplicateResourceException;
import com.cryptoexchange.common.exception.InsufficientBalanceException;
import com.cryptoexchange.common.response.ApiErrorResponse;
import com.cryptoexchange.common.response.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpWalletClientTest {

    private static final UUID USER_ID = UUID.fromString("01930000-0000-7000-8000-000000000101");
    private static final UUID ORDER_ID = UUID.fromString("01930000-0000-7000-8000-000000000202");

    private MockRestServiceServer mockServer;
    private ObjectMapper objectMapper;
    private HttpWalletClient walletClient;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        RestClient.Builder builder = RestClient.builder().baseUrl("http://wallet-service:8083");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        walletClient = new HttpWalletClient(builder.build(), objectMapper);
    }

    @Test
    @DisplayName("reserve returns ReserveBalanceResponse on 200 OK")
    void shouldReturnReserveResponseOn200() throws Exception {
        ReserveBalanceRequest req =
                new ReserveBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));
        ReserveBalanceResponse expected =
                new ReserveBalanceResponse(
                        USER_ID,
                        ORDER_ID,
                        "USDT",
                        new BigDecimal("500.00"),
                        new BigDecimal("1500.00"));

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andRespond(
                        withSuccess(
                                objectMapper.writeValueAsString(ApiResponse.ok(expected)),
                                MediaType.APPLICATION_JSON));

        ReserveBalanceResponse actual = walletClient.reserve(req);

        assertThat(actual.orderId()).isEqualTo(ORDER_ID);
        assertThat(actual.asset().code()).isEqualTo("USDT");
        assertThat(actual.reservedAmount()).isEqualByComparingTo("500.00");
        mockServer.verify();
    }

    @Test
    @DisplayName("reserve throws SERVICE_UNAVAILABLE when response body is empty")
    void shouldThrowServiceUnavailableOnEmptyBody() {
        ReserveBalanceRequest req =
                new ReserveBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }

    @Test
    @DisplayName("reserve translates 400 INSUFFICIENT_BALANCE to InsufficientBalanceException")
    void shouldTranslateInsufficientBalance() throws Exception {
        ReserveBalanceRequest req =
                new ReserveBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));
        ApiErrorResponse error =
                ApiErrorResponse.of(
                        400,
                        ErrorCode.INSUFFICIENT_BALANCE.name(),
                        "Insufficient available balance for USDT",
                        "/internal/v1/wallets/reserve",
                        "trace-1");

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(
                        withBadRequest()
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(objectMapper.writeValueAsString(error)));

        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(InsufficientBalanceException.class)
                .hasMessage("Insufficient available balance for USDT");
    }

    @Test
    @DisplayName("reserve translates 400 non-balance error to INVALID_INPUT")
    void shouldTranslateOther400ToInvalidInput() throws Exception {
        ReserveBalanceRequest req =
                new ReserveBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));
        ApiErrorResponse error =
                ApiErrorResponse.of(
                        400,
                        ErrorCode.INVALID_AMOUNT.name(),
                        "Amount exceeds 8 decimals",
                        "/internal/v1/wallets/reserve",
                        "trace-1");

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(
                        withBadRequest()
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(objectMapper.writeValueAsString(error)));

        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
    }

    @Test
    @DisplayName("reserve translates 409 CONCURRENT_MODIFICATION and 409 DUPLICATE_RESOURCE")
    void shouldTranslate409Errors() throws Exception {
        ReserveBalanceRequest req =
                new ReserveBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));
        ApiErrorResponse concurrentErr =
                ApiErrorResponse.of(
                        409,
                        ErrorCode.CONCURRENT_MODIFICATION.name(),
                        "Optimistic lock exhausted",
                        "/internal/v1/wallets/reserve",
                        "trace-1");

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(
                        withStatus(HttpStatus.CONFLICT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(objectMapper.writeValueAsString(concurrentErr)));

        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CONCURRENT_MODIFICATION);

        mockServer.reset();
        ApiErrorResponse dupErr =
                ApiErrorResponse.of(
                        409,
                        ErrorCode.DUPLICATE_RESOURCE.name(),
                        "Conflicting reservation",
                        "/internal/v1/wallets/reserve",
                        "trace-2");
        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(
                        withStatus(HttpStatus.CONFLICT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .body(objectMapper.writeValueAsString(dupErr)));

        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    @DisplayName("reserve translates unexpected 4xx, 5xx, and IO errors to SERVICE_UNAVAILABLE")
    void shouldTranslateServerAndNetworkErrorsToServiceUnavailable() {
        ReserveBalanceRequest req =
                new ReserveBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(withResourceNotFound());
        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);

        mockServer.reset();
        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(withServerError());
        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);

        mockServer.reset();
        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/reserve"))
                .andRespond(
                        request -> {
                            throw new IOException("Connection timed out");
                        });
        assertThatThrownBy(() -> walletClient.reserve(req))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }

    @Test
    @DisplayName("release posts ReleaseBalanceRequest to /internal/v1/wallets/release")
    void shouldPostReleaseRequestToWalletService() {
        ReleaseBalanceRequest req =
                new ReleaseBalanceRequest(USER_ID, ORDER_ID, "USDT", new BigDecimal("500.00"));

        mockServer
                .expect(requestTo("http://wallet-service:8083/internal/v1/wallets/release"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        walletClient.release(req);

        mockServer.verify();
    }
}
