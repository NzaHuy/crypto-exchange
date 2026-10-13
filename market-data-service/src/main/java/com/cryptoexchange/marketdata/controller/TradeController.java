package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.TradeResponse;
import com.cryptoexchange.marketdata.service.TradeQueryService;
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
    @GetMapping("/trades/{symbol}")
    public ResponseEntity<ApiResponse<List<TradeResponse>>> getRecentTrades(
            @PathVariable("symbol") String rawSymbol,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        Symbol symbol = Symbol.parse(rawSymbol);
        List<TradeResponse> responses = tradeQueryService.getRecentTrades(symbol, limit);
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }
}
