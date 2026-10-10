package com.cryptoexchange.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.common.model.Asset;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TradeParticipantTest {

    private final UUID orderId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final Asset feeAsset = Asset.of("USDT");

    @Test
    @DisplayName("TradeParticipant rejects null required fields with NullPointerException")
    void shouldRejectNullRequiredFields() {
        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        null,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("orderId must not be null");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        null,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("userId must not be null");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        null,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("side must not be null");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        null,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("fee must not be null");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        (Asset) null,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("feeAsset must not be null");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        null,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("status must not be null");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        null,
                                        null,
                                        null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("cumulativeFilledQuantity must not be null");
    }

    @Test
    @DisplayName("TradeParticipant rejects negative numbers with IllegalArgumentException")
    void shouldRejectNegativeNumbers() {
        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        new BigDecimal("-0.01"),
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fee must not be negative");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        new BigDecimal("-1.0"),
                                        null,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cumulativeFilledQuantity must not be negative");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        BigDecimal.ZERO,
                                        null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("orderPrice must be strictly positive");

        assertThatThrownBy(
                        () ->
                                new TradeParticipant(
                                        orderId,
                                        userId,
                                        OrderSide.BUY,
                                        BigDecimal.ZERO,
                                        feeAsset,
                                        OrderStatus.FILLED,
                                        BigDecimal.ONE,
                                        null,
                                        new BigDecimal("-5.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("releasedQuoteAmount must not be negative");
    }

    @Test
    @DisplayName("TradeParticipant creates successfully and resolves helper methods")
    void shouldCreateSuccessfullyAndResolveHelpers() {
        TradeParticipant buyer =
                new TradeParticipant(
                        orderId,
                        userId,
                        OrderSide.BUY,
                        new BigDecimal("0.50"),
                        "USDT",
                        OrderStatus.PARTIALLY_FILLED,
                        new BigDecimal("1.25"),
                        new BigDecimal("50000.00"),
                        new BigDecimal("100.00"));

        assertThat(buyer.isBuy()).isTrue();
        assertThat(buyer.isSell()).isFalse();
        assertThat(buyer.feeAsset()).isEqualTo(feeAsset);
        assertThat(buyer.fee()).isEqualTo(new BigDecimal("0.50"));
        assertThat(buyer.orderPrice()).isEqualTo(new BigDecimal("50000.00"));
        assertThat(buyer.releasedQuoteAmount()).isEqualTo(new BigDecimal("100.00"));

        TradeParticipant seller =
                new TradeParticipant(
                        orderId,
                        userId,
                        OrderSide.SELL,
                        BigDecimal.ZERO,
                        feeAsset,
                        OrderStatus.FILLED,
                        new BigDecimal("2.0"),
                        null,
                        null);

        assertThat(seller.isBuy()).isFalse();
        assertThat(seller.isSell()).isTrue();
        assertThat(seller.orderPrice()).isNull();
        assertThat(seller.releasedQuoteAmount()).isNull();
    }
}
