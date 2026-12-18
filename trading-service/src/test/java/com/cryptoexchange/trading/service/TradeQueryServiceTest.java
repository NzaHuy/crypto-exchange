package com.cryptoexchange.trading.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.util.CursorUtils;
import com.cryptoexchange.common.util.CursorUtils.DecodedCursor;
import com.cryptoexchange.trading.domain.TradeEntity;
import com.cryptoexchange.trading.dto.TradeResponse;
import com.cryptoexchange.trading.repository.TradeRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TradeQueryServiceTest {

    private static final UUID USER_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID TRADE_ID = UUID.fromString("ab000000-0000-0000-0000-000000000002");
    private static final Instant EXECUTED_AT = Instant.parse("2026-12-01T10:30:00.123456Z");

    @Mock private TradeRepository repository;
    @InjectMocks private TradeQueryService service;

    @ParameterizedTest
    @EnumSource(OrderSide.class)
    void mapsTheCallersSideAndBuildsTheCursorFromTheEmittedTrade(OrderSide callerSide) {
        UUID buyerOrderId = UUID.randomUUID();
        UUID sellerOrderId = UUID.randomUUID();
        UUID counterparty = UUID.randomUUID();
        boolean buyer = callerSide == OrderSide.BUY;
        TradeEntity trade = mock(TradeEntity.class);
        when(trade.getId()).thenReturn(TRADE_ID);
        when(trade.getSymbol()).thenReturn("BTC_USDT");
        when(trade.getExecutedAt()).thenReturn(EXECUTED_AT);
        when(trade.getPrice()).thenReturn(new BigDecimal("12.34000000"));
        when(trade.getQuantity()).thenReturn(new BigDecimal("1.00000000"));
        when(trade.getQuoteQuantity()).thenReturn(new BigDecimal("12.34000000"));
        when(trade.getMakerSide()).thenReturn(OrderSide.BUY);
        when(trade.buyer())
                .thenReturn(
                        new TradeEntity.Participant(
                                buyer ? USER_ID : counterparty,
                                buyerOrderId,
                                new BigDecimal("0.00000001"),
                                "BTC"));
        when(trade.seller())
                .thenReturn(
                        new TradeEntity.Participant(
                                buyer ? counterparty : USER_ID,
                                sellerOrderId,
                                new BigDecimal("0.02000000"),
                                "USDT"));
        when(repository.findHistory(USER_ID, "BTC_USDT", null, 2))
                .thenReturn(List.of(trade, mock(TradeEntity.class)));

        var response = service.getHistory(USER_ID, "btc-usdt", null, "1");

        assertThat(response.data())
                .containsExactly(
                        new TradeResponse(
                                TRADE_ID,
                                buyer ? buyerOrderId : sellerOrderId,
                                "BTC_USDT",
                                EXECUTED_AT,
                                callerSide,
                                buyer,
                                new BigDecimal("12.34000000"),
                                new BigDecimal("1.00000000"),
                                new BigDecimal("12.34000000"),
                                new BigDecimal(buyer ? "0.00000001" : "0.02000000"),
                                buyer ? "BTC" : "USDT"));
        assertThat(response.pagination().hasMore()).isTrue();
        assertThat(CursorUtils.decode(response.pagination().nextCursor()))
                .isEqualTo(new DecodedCursor(EXECUTED_AT, TRADE_ID));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "0", "-1", "101", "1.5", "2147483648"})
    void rejectsInvalidLimits(String limit) {
        assertThatThrownBy(() -> service.getHistory(USER_ID, null, null, limit))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error ->
                                assertThat(error.getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "BTC/USDT"})
    void rejectsMalformedSymbols(String symbol) {
        assertThatThrownBy(() -> service.getHistory(USER_ID, symbol, null, null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error ->
                                assertThat(error.getErrorCode())
                                        .isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @ParameterizedTest
    @MethodSource("invalidCursors")
    void rejectsInvalidCursorWithoutEchoingInput(String cursor) {
        assertThatThrownBy(() -> service.getHistory(USER_ID, null, cursor, null))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> {
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                            assertThat(error.getMessage()).isEqualTo("Invalid pagination cursor");
                        });
    }

    static Stream<String> invalidCursors() {
        return Stream.of(
                "",
                "!",
                "A".repeat(129),
                CursorUtils.encode(EXECUTED_AT),
                CursorUtils.encode(EXECUTED_AT.plusNanos(1), TRADE_ID),
                CursorUtils.encode(Instant.parse("+294277-01-01T00:00:00Z"), TRADE_ID),
                CursorUtils.encode(Instant.parse("-4713-11-23T23:59:59.999999Z"), TRADE_ID),
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                (EXECUTED_AT + "_1-1-1-1-1").getBytes(StandardCharsets.UTF_8)),
                " " + CursorUtils.encode(EXECUTED_AT, TRADE_ID));
    }
}
