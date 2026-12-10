package com.cryptoexchange.trading.client;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * RestClient-based implementation of {@link WalletClient} targeting {@code POST
 * /internal/v1/wallets/reserve} with strict error translation and no automatic retries.
 */
@Component
public class HttpWalletClient implements WalletClient {

    private static final Logger log = LoggerFactory.getLogger(HttpWalletClient.class);
    private static final String RESERVE_PATH = "/internal/v1/wallets/reserve";
    private static final String RELEASE_PATH = "/internal/v1/wallets/release";
    private static final ParameterizedTypeReference<ApiResponse<ReserveBalanceResponse>>
            RESERVE_RESPONSE_TYPE = new ParameterizedTypeReference<>() {};

    private final RestClient walletRestClient;
    private final ObjectMapper objectMapper;

    public HttpWalletClient(RestClient walletRestClient, ObjectMapper objectMapper) {
        this.walletRestClient = walletRestClient;
        this.objectMapper = objectMapper.copy();
    }

    @Override
    public ReserveBalanceResponse reserve(ReserveBalanceRequest request) {
        try {
            ApiResponse<ReserveBalanceResponse> envelope =
                    walletRestClient
                            .post()
                            .uri(RESERVE_PATH)
                            .contentType(MediaType.APPLICATION_JSON)
                            .accept(MediaType.APPLICATION_JSON)
                            .body(request)
                            .retrieve()
                            .body(RESERVE_RESPONSE_TYPE);

            if (envelope == null || envelope.data() == null) {
                log.error(
                        "Empty response body from Wallet Service reserve for orderId={}",
                        request.orderId());
                throw new BusinessException(
                        ErrorCode.SERVICE_UNAVAILABLE, "Wallet service returned an empty response");
            }
            return envelope.data();
        } catch (HttpClientErrorException ex) {
            throw translateClientError(ex, request);
        } catch (HttpServerErrorException ex) {
            log.error(
                    "Wallet Service returned {} for orderId={}: {}",
                    ex.getStatusCode().value(),
                    request.orderId(),
                    ex.getMessage());
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE, "Wallet service is temporarily unavailable");
        } catch (ResourceAccessException ex) {
            log.error(
                    "Wallet Service unreachable or timed out for orderId={}: {}",
                    request.orderId(),
                    ex.getMessage());
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE, "Wallet service is temporarily unavailable");
        }
    }

    @Override
    public void release(ReleaseBalanceRequest request) {
        walletRestClient
                .post()
                .uri(RELEASE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .toBodilessEntity();
    }

    private BusinessException translateClientError(
            HttpClientErrorException ex, ReserveBalanceRequest request) {
        ApiErrorResponse errorBody = parseErrorBody(ex.getResponseBodyAsString());
        String code = errorBody != null ? errorBody.code() : null;
        String message = errorBody != null ? errorBody.message() : null;
        int status = ex.getStatusCode().value();

        if (status == 400) {
            if (ErrorCode.INSUFFICIENT_BALANCE.name().equals(code)) {
                return new InsufficientBalanceException(
                        message != null
                                ? message
                                : ErrorCode.INSUFFICIENT_BALANCE.getDefaultMessage());
            }
            return new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    message != null ? message : "Wallet service rejected reservation request");
        }

        if (status == 409) {
            if (ErrorCode.DUPLICATE_RESOURCE.name().equals(code)) {
                return new DuplicateResourceException(
                        ErrorCode.DUPLICATE_RESOURCE,
                        message != null
                                ? message
                                : ErrorCode.DUPLICATE_RESOURCE.getDefaultMessage());
            }
            return new BusinessException(
                    ErrorCode.CONCURRENT_MODIFICATION,
                    message != null
                            ? message
                            : ErrorCode.CONCURRENT_MODIFICATION.getDefaultMessage());
        }

        log.error(
                "Unexpected {} client error from Wallet Service for orderId={}: {}",
                status,
                request.orderId(),
                ex.getMessage());
        return new BusinessException(
                ErrorCode.SERVICE_UNAVAILABLE, "Wallet service rejected reservation request");
    }

    private ApiErrorResponse parseErrorBody(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, ApiErrorResponse.class);
        } catch (Exception e) {
            log.debug("Could not parse Wallet Service error payload as ApiErrorResponse", e);
            return null;
        }
    }
}
