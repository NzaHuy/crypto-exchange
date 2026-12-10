package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.DepthResponse;
import com.cryptoexchange.marketdata.service.DepthQueryService;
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
    @GetMapping("/depth/{symbol}")
    public ResponseEntity<ApiResponse<DepthResponse>> getDepth(
            @PathVariable("symbol") String rawSymbol,
            @RequestParam(name = "limit", defaultValue = "" + DepthQueryService.DEFAULT_LIMIT)
                    int limit) {
        Symbol symbol = Symbol.parse(rawSymbol);
        DepthResponse response = depthQueryService.getDepth(symbol, limit);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}
