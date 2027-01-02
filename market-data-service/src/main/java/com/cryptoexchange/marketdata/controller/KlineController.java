package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import com.cryptoexchange.marketdata.service.KlineQueryService;
import com.cryptoexchange.openapi.annotation.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Objects;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST controller exposing historical OHLCV candlestick (Kline) bars in Binance-compatible
 * array-of-arrays format.
 *
 * <p>Endpoints are unauthenticated for high-throughput public consumption.
 */
@RestController
@Tag(
        name = "Candlesticks (Klines)",
        description = "Historical OHLCV candlestick bars in Binance-compatible array format.")
public class KlineController {

    private final KlineQueryService klineQueryService;

    public KlineController(KlineQueryService klineQueryService) {
        this.klineQueryService =
                Objects.requireNonNull(klineQueryService, "klineQueryService must not be null");
    }

    /**
     * Retrieves historical candlesticks for a trading pair and timeframe interval.
     *
     * <p>Normalizes casing and separators (e.g. {@code btc_usdt} or {@code BTC-USDT} to canonical
     * {@code BTC_USDT}).
     *
     * @param rawSymbol trading pair symbol path variable
     * @param rawInterval required candlestick interval code ({@code 1m}, {@code 5m}, {@code 15m},
     *     {@code 1h}, {@code 4h}, {@code 1d})
     * @param startTime optional inclusive start timestamp in epoch milliseconds
     * @param endTime optional inclusive end timestamp in epoch milliseconds
     * @param limit maximum number of candlesticks to return (1 to 1000, default 500)
     * @return 200 OK with chronological Binance array-of-arrays wrapped in ApiResponse envelope
     */
    @Operation(
            summary = "Get historical candlesticks (Klines)",
            description =
                    "Retrieves chronological OHLCV candlestick bars for a supported trading pair"
                            + " and candle interval in Binance-compatible 12-element array format.")
    @ApiError(
            status = 404,
            description = "Trading pair symbol is not supported",
            codes = ErrorCode.TRADING_PAIR_NOT_FOUND)
    @GetMapping("/klines/{symbol}")
    public ResponseEntity<ApiResponse<List<KlineResponse>>> getKlines(
            @Parameter(
                            name = "symbol",
                            description =
                                    "Trading pair symbol (e.g. BTC_USDT; accepts case-insensitive"
                                            + " underscore or hyphen forms)",
                            example = "BTC_USDT",
                            schema = @Schema(type = "string", example = "BTC_USDT"))
                    @PathVariable("symbol")
                    String rawSymbol,
            @Parameter(
                            name = "interval",
                            description = "Candlestick aggregation interval",
                            example = "1m",
                            schema =
                                    @Schema(
                                            type = "string",
                                            allowableValues = {"1m", "5m", "15m", "1h", "4h", "1d"},
                                            example = "1m"))
                    @RequestParam("interval")
                    String rawInterval,
            @Parameter(
                            name = "startTime",
                            description =
                                    "Optional inclusive start timestamp in UTC epoch milliseconds",
                            example = "1735689600000",
                            schema = @Schema(type = "integer", format = "int64", minimum = "0"))
                    @RequestParam(name = "startTime", required = false)
                    Long startTime,
            @Parameter(
                            name = "endTime",
                            description =
                                    "Optional inclusive end timestamp in UTC epoch milliseconds",
                            example = "1735776000000",
                            schema = @Schema(type = "integer", format = "int64", minimum = "0"))
                    @RequestParam(name = "endTime", required = false)
                    Long endTime,
            @Parameter(
                            name = "limit",
                            description =
                                    "Maximum number of candlestick bars to return (1 to 1000)",
                            example = "500",
                            schema =
                                    @Schema(
                                            type = "integer",
                                            minimum = "1",
                                            maximum = "1000",
                                            defaultValue = "500"))
                    @RequestParam(name = "limit", defaultValue = "500")
                    int limit) {
        Symbol symbol = Symbol.parse(rawSymbol);
        CandleInterval interval = CandleInterval.fromCode(rawInterval);
        List<KlineResponse> responses =
                klineQueryService.getKlines(symbol, interval, startTime, endTime, limit);
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }
}
