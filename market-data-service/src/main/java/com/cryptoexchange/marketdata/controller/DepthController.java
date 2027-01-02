package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.DepthResponse;
import com.cryptoexchange.marketdata.service.DepthQueryService;
import com.cryptoexchange.openapi.annotation.ApiError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST controller exposing L2 Order Book Depth snapshots.
 *
 * <p>Endpoints are unauthenticated for high-throughput public consumption.
 */
@RestController
@Tag(name = "Order Book Depth", description = "Public Level-2 order book depth snapshots.")
public class DepthController {

    private final DepthQueryService depthQueryService;

    public DepthController(DepthQueryService depthQueryService) {
        this.depthQueryService =
                Objects.requireNonNull(depthQueryService, "depthQueryService must not be null");
    }

    /**
     * Retrieves the cached L2 order book depth snapshot for a single trading pair.
     *
     * <p>Normalizes casing and separators (e.g. {@code btc_usdt} or {@code BTC-USDT} to canonical
     * {@code BTC_USDT}).
     *
     * @param rawSymbol trading pair symbol path variable
     * @param limit maximum number of price levels to return per side (1 to 20, default 20)
     * @return 200 OK with DepthResponse wrapped in ApiResponse envelope
     */
    @Operation(
            summary = "Get L2 order book depth snapshot",
            description =
                    "Retrieves the cached Level-2 order book depth snapshot (bids descending, asks"
                            + " ascending) for a supported trading pair.")
    @ApiError(
            status = 404,
            description = "Trading pair symbol is not supported",
            codes = ErrorCode.TRADING_PAIR_NOT_FOUND)
    @ApiError(
            status = 503,
            description = "Order book depth cache is still initializing for the symbol",
            codes = ErrorCode.SERVICE_UNAVAILABLE)
    @GetMapping("/depth/{symbol}")
    public ResponseEntity<ApiResponse<DepthResponse>> getDepth(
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
                            description =
                                    "Maximum number of price levels to return per side (1 to 20)",
                            example = "20",
                            schema =
                                    @Schema(
                                            type = "integer",
                                            minimum = "1",
                                            maximum = "20",
                                            defaultValue = "20"))
                    @RequestParam(
                            name = "limit",
                            defaultValue = "" + DepthQueryService.DEFAULT_LIMIT)
                    int limit) {
        Symbol symbol = Symbol.parse(rawSymbol);
        DepthResponse response = depthQueryService.getDepth(symbol, limit);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}
