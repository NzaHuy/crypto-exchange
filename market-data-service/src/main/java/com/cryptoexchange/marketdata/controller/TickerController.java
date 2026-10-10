package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.TickerResponse;
import com.cryptoexchange.marketdata.service.TickerQueryService;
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
    @GetMapping("/ticker/{symbol}")
    public ResponseEntity<ApiResponse<TickerResponse>> getTickerBySymbol(
            @PathVariable("symbol") String rawSymbol) {
        if (rawSymbol == null || rawSymbol.isBlank()) {
            throw new IllegalArgumentException("Trading pair symbol must not be blank");
        }
        String normalized = rawSymbol.trim().toUpperCase().replace('-', '_');
        Symbol symbol = Symbol.of(normalized);
        TickerResponse response = tickerQueryService.getTicker(symbol);
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    /**
     * Retrieves 24-hour rolling ticker statistics for all supported trading pairs.
     *
     * @return 200 OK with list of TickerResponse wrapped in ApiResponse envelope
     */
    @GetMapping("/ticker")
    public ResponseEntity<ApiResponse<List<TickerResponse>>> getAllTickers() {
        List<TickerResponse> responses = tickerQueryService.getAllTickers();
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }
}
