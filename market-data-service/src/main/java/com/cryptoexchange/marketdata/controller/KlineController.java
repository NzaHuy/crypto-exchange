package com.cryptoexchange.marketdata.controller;

import com.cryptoexchange.common.enums.CandleInterval;
import com.cryptoexchange.common.model.Symbol;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.marketdata.dto.response.KlineResponse;
import com.cryptoexchange.marketdata.service.KlineQueryService;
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
    @GetMapping("/klines/{symbol}")
    public ResponseEntity<ApiResponse<List<KlineResponse>>> getKlines(
            @PathVariable("symbol") String rawSymbol,
            @RequestParam("interval") String rawInterval,
            @RequestParam(name = "startTime", required = false) Long startTime,
            @RequestParam(name = "endTime", required = false) Long endTime,
            @RequestParam(name = "limit", defaultValue = "500") int limit) {
        Symbol symbol = Symbol.parse(rawSymbol);
        CandleInterval interval = CandleInterval.fromCode(rawInterval);
        List<KlineResponse> responses =
                klineQueryService.getKlines(symbol, interval, startTime, endTime, limit);
        return ResponseEntity.ok(ApiResponse.ok(responses));
    }
}
