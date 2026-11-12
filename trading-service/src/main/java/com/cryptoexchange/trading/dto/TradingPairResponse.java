package com.cryptoexchange.trading.dto;

import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Public DTO representing a trading pair response for REST APIs. Formats all numeric BigDecimal
 * fields as strings per ADR 0005 to prevent JavaScript precision loss.
 */
public record TradingPairResponse(
        UUID id,
        String symbol,
        String displaySymbol,
        String baseAsset,
        String quoteAsset,
        TradingPairStatus status,
        int pricePrecision,
        int quantityPrecision,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal tickSize,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal stepSize,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal minQuantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal maxQuantity,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal minPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal maxPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal minNotional,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal makerFeeRate,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal takerFeeRate) {

    /**
     * Maps a TradingPair domain entity to a TradingPairResponse DTO.
     *
     * @param pair domain entity
     * @return response DTO
     */
    public static TradingPairResponse from(TradingPair pair) {
        return new TradingPairResponse(
                pair.getId(),
                pair.getSymbol(),
                pair.getDisplaySymbol(),
                pair.getBaseAsset(),
                pair.getQuoteAsset(),
                pair.getStatus(),
                pair.getPricePrecision(),
                pair.getQuantityPrecision(),
                pair.getTickSize(),
                pair.getStepSize(),
                pair.getMinQuantity(),
                pair.getMaxQuantity(),
                pair.getMinPrice(),
                pair.getMaxPrice(),
                pair.getMinNotional(),
                pair.getMakerFeeRate(),
                pair.getTakerFeeRate());
    }
}
