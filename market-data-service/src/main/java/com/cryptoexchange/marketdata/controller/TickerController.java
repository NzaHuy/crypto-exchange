package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
import com.cryptoexchange.marketdata.service.TickerQueryService;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST controller exposing 24-hour rolling ticker statistics.
 *
 * <p>Endpoints are exposed without authentication for high-throughput public consumption.
 */
@RestController
@Tag(name = "Tickers", description = "Public 24-hour rolling market ticker statistics.")
public class TickerController {

    private final TickerQueryService tickerQueryService;

    public TickerController(TickerQueryService tickerQueryService) {
        this.tickerQueryService =
                Objects.requireNonNull(tickerQueryService, "tickerQueryService must not be null");
    }

    /**
     * Retrieves 24-hour rolling ticker statistics for a single trading pair.
     *
     * <p>Normalizes casing and separators (e.g. {@code btc_usdt} or {@code BTC-USDT} to canonical
     * {@code BTC_USDT}).
     *
     * @param rawSymbol trading pair symbol path variable
     * @return 200 OK with TickerResponse wrapped in ApiResponse envelope
     */
    @Operation(
            summary = "Get 24-hour ticker by symbol",
            description =
                    "Retrieves 24-hour rolling ticker statistics for a single supported trading"
                            + " pair. Accepts case-insensitive underscore or hyphen forms and"
                            + " normalizes to canonical BASE_QUOTE format.")
    @ApiError(
            status = 404,
            description = "Trading pair symbol is not supported",
            codes = ErrorCode.TRADING_PAIR_NOT_FOUND)
    @ApiError(
            status = 404,
            description = "Cached ticker snapshot for the symbol is corrupted",
            codes = ErrorCode.RESOURCE_NOT_FOUND)
    @ApiError(
            status = 503,
            description = "Market data ticker cache is still initializing for the symbol",
            codes = ErrorCode.SERVICE_UNAVAILABLE)
    @GetMapping("/ticker/{symbol}")
    public ResponseEntity<ApiResponse<TickerResponse>> getTickerBySymbol(
            @Parameter(
                            name = "symbol",
                            description =
                                    "Trading pair symbol (e.g. BTC_USDT; accepts case-insensitive"
                                            + " underscore or hyphen forms)",
                            example = "BTC_USDT",
                            schema = @Schema(type = "string", example = "BTC_USDT"))
                    @PathVariable("symbol")
                    String rawSymbol) {
        Symbol symbol = Symbol.parse(rawSymbol);
        TickerResponse response = tickerQueryService.getTicker(symbol);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Retrieves 24-hour rolling ticker statistics for all supported trading pairs.
     *
     * @return 200 OK with list of TickerResponse wrapped in ApiResponse envelope
     */
    @Operation(
            summary = "List all 24-hour tickers",
            description =
                    "Retrieves 24-hour rolling ticker statistics for all supported trading pairs"
                            + " currently available in cache.")
    @GetMapping("/ticker")
    public ResponseEntity<ApiResponse<List<TickerResponse>>> getAllTickers() {
        List<TickerResponse> responses = tickerQueryService.getAllTickers();
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }
}
