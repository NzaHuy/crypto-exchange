package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import com.cryptoexchange.marketdata.service.TradeQueryService;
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
 * Public REST controller exposing recent executed market trades.
 *
 * <p>Endpoints are unauthenticated for high-throughput public consumption.
 */
@RestController
@Tag(name = "Public Trades", description = "Public anonymized recent executed market trade ticks.")
public class TradeController {

    private final TradeQueryService tradeQueryService;

    public TradeController(TradeQueryService tradeQueryService) {
        this.tradeQueryService =
                Objects.requireNonNull(tradeQueryService, "tradeQueryService must not be null");
    }

    /**
     * Retrieves recent executed public trades for a single trading pair.
     *
     * <p>Normalizes casing and separators (e.g. {@code btc_usdt} or {@code BTC-USDT} to canonical
     * {@code BTC_USDT}).
     *
     * @param rawSymbol trading pair symbol path variable
     * @param limit maximum number of trades to return (1 to 500, default 50)
     * @return 200 OK with list of TradeResponse wrapped in ApiResponse envelope
     */
    @Operation(
            summary = "Get recent public trades",
            description =
                    "Retrieves recent anonymized executed public trades for a supported trading"
                            + " pair, ordered most recent first.")
    @ApiError(
            status = 404,
            description = "Trading pair symbol is not supported",
            codes = ErrorCode.TRADING_PAIR_NOT_FOUND)
    @GetMapping("/trades/{symbol}")
    public ResponseEntity<ApiResponse<List<TradeResponse>>> getRecentTrades(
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
                            name = "limit",
                            description = "Maximum number of recent trades to return (1 to 500)",
                            example = "50",
                            schema =
                                    @Schema(
                                            type = "integer",
                                            minimum = "1",
                                            maximum = "500",
                                            defaultValue = "50"))
                    @RequestParam(name = "limit", defaultValue = "50")
                    int limit) {
        Symbol symbol = Symbol.parse(rawSymbol);
        List<TradeResponse> responses = tradeQueryService.getRecentTrades(symbol, limit);
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }
}
