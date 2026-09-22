package com.cryptoexchange.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.cryptoexchange.common.enums.ErrorCode;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BusinessExceptionTest {

    @Test
    @DisplayName("BusinessException preserves ErrorCode and HttpStatus")
    void shouldPreserveErrorCodeAndStatus() {
        BusinessException ex =
                new BusinessException(ErrorCode.FORBIDDEN, "Custom forbidden message");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(ex.getHttpStatus()).isEqualTo(403);
        assertThat(ex.getMessage()).isEqualTo("Custom forbidden message");
    }

    @Test
    @DisplayName("ResourceNotFoundException formats message with resource and ID")
    void shouldFormatResourceNotFoundMessage() {
        ResourceNotFoundException ex = new ResourceNotFoundException("Order", "ord-123");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(ex.getHttpStatus()).isEqualTo(404);
        assertThat(ex.getMessage()).contains("Order not found with id: ord-123");
    }

    @Test
    @DisplayName("ResourceNotFoundException supports granular ErrorCode")
    void shouldSupportGranularErrorCode() {
        ResourceNotFoundException ex1 =
                new ResourceNotFoundException(ErrorCode.ORDER_NOT_FOUND, "Order", "ord-456");
        assertThat(ex1.getErrorCode()).isEqualTo(ErrorCode.ORDER_NOT_FOUND);
        assertThat(ex1.getHttpStatus()).isEqualTo(404);
        assertThat(ex1.getMessage()).contains("Order not found with id: ord-456");

        ResourceNotFoundException ex2 =
                new ResourceNotFoundException(
                        ErrorCode.WALLET_NOT_FOUND, "Wallet missing for user");
        assertThat(ex2.getErrorCode()).isEqualTo(ErrorCode.WALLET_NOT_FOUND);
        assertThat(ex2.getHttpStatus()).isEqualTo(404);
        assertThat(ex2.getMessage()).isEqualTo("Wallet missing for user");
    }

    @Test
    @DisplayName("InsufficientBalanceException formats asset, required, and available amounts")
    void shouldFormatInsufficientBalanceMessage() {
        InsufficientBalanceException ex =
                new InsufficientBalanceException(
                        "USDT", new BigDecimal("100.00"), new BigDecimal("25.00"));
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_BALANCE);
        assertThat(ex.getHttpStatus()).isEqualTo(400);
        assertThat(ex.getMessage())
                .contains("Insufficient USDT balance: required 100.00, available 25.00");
    }

    @Test
    @DisplayName("DuplicateResourceException maps to 409 Conflict")
    void shouldMapDuplicateResourceTo409() {
        DuplicateResourceException ex = new DuplicateResourceException("Resource already exists");
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_RESOURCE);
        assertThat(ex.getHttpStatus()).isEqualTo(409);
    }
}
