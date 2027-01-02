package com.cryptoexchange.marketdata.dto.response;

import com.cryptoexchange.common.enums.OrderSide;
import com.cryptoexchange.common.model.Symbol;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Public REST API response representation of an executed trade tick.
 *
 * <p>All financial quantities and prices are typed as {@link BigDecimal} and formatted as decimal
 * strings during JSON serialization via {@link JsonFormat} per ADR 0005 to prevent floating-point
 * precision loss across Web and Mobile JSON parsers.
 *
 * @param id unique trade identifier
 * @param sequence monotonic matching sequence number
 * @param symbol canonical trading pair symbol (e.g. BTC_USDT)
 * @param price matched execution price
 * @param quantity matched execution quantity
 * @param quoteQuantity total quote asset volume
 * @param executedAt execution timestamp in UTC
 * @param makerSide liquidity provider side (BUY or SELL)
 * @param isBuyerMaker true if maker order was a BUY order
 */
@Schema(description = "Public anonymized executed trade tick.")
public record TradeResponse(
        @Schema(
                        description = "Unique trade identifier",
                        example = "01942c5c-6b3e-7000-8000-000000000001")
                UUID id,
        @Schema(description = "Monotonic matching sequence number", example = "10042")
                long sequence,
        @Schema(description = "Canonical trading pair symbol", example = "BTC_USDT") Symbol symbol,
        @Schema(description = "Matched execution price", example = "65000.50")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal price,
        @Schema(description = "Matched base asset quantity", example = "0.25000000")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal quantity,
        @Schema(
                        description = "Total quote asset volume (price * quantity)",
                        example = "16250.12500000")
                @JsonFormat(shape = JsonFormat.Shape.STRING)
                BigDecimal quoteQuantity,
        @Schema(description = "Execution timestamp in UTC", example = "2025-01-01T00:00:00Z")
                Instant executedAt,
        @Schema(description = "Liquidity provider (maker) side", example = "BUY")
                OrderSide makerSide,
        @Schema(description = "True if the maker order was a BUY order", example = "true")
                boolean isBuyerMaker) {

    public TradeResponse {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(symbol, "symbol must not be null");
        Objects.requireNonNull(price, "price must not be null");
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(quoteQuantity, "quoteQuantity must not be null");
        Objects.requireNonNull(executedAt, "executedAt must not be null");
        Objects.requireNonNull(makerSide, "makerSide must not be null");
    }

    /**
     * Factory constructor computing the {@code isBuyerMaker} flag from {@link OrderSide}.
     *
     * @param id unique trade identifier
     * @param sequence monotonic matching sequence number
     * @param symbol canonical trading pair symbol
     * @param price matched execution price
     * @param quantity matched execution quantity
     * @param quoteQuantity total quote asset volume
     * @param executedAt execution timestamp in UTC
     * @param makerSide liquidity provider side
     * @return constructed TradeResponse
     */
    public static TradeResponse of(
            UUID id,
            long sequence,
            Symbol symbol,
            BigDecimal price,
            BigDecimal quantity,
            BigDecimal quoteQuantity,
            Instant executedAt,
            OrderSide makerSide) {
        Objects.requireNonNull(makerSide, "makerSide must not be null");
        boolean isBuyerMaker = makerSide == OrderSide.BUY;
        return new TradeResponse(
                id,
                sequence,
                symbol,
                price,
                quantity,
                quoteQuantity,
                executedAt,
                makerSide,
                isBuyerMaker);
    }

    /**
     * Overloaded factory constructor converting a string symbol into {@link Symbol}.
     *
     * @param id unique trade identifier
     * @param sequence monotonic matching sequence number
     * @param symbol canonical trading pair symbol string
     * @param price matched execution price
     * @param quantity matched execution quantity
     * @param quoteQuantity total quote asset volume
     * @param executedAt execution timestamp in UTC
     * @param makerSide liquidity provider side
     * @return constructed TradeResponse
     */
    public static TradeResponse of(
            UUID id,
            long sequence,
            String symbol,
            BigDecimal price,
            BigDecimal quantity,
            BigDecimal quoteQuantity,
            Instant executedAt,
            OrderSide makerSide) {
        Objects.requireNonNull(symbol, "symbol must not be null");
        return of(
                id,
                sequence,
                Symbol.of(symbol),
                price,
                quantity,
                quoteQuantity,
                executedAt,
                makerSide);
    }
}
