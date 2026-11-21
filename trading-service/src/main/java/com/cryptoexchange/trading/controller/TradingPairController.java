package com.cryptoexchange.trading.controller;

import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.dto.TradingPairResponse;
import com.cryptoexchange.trading.service.TradingPairService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** REST controller exposing public trading pair catalog metadata. */
@RestController
public class TradingPairController {

    private static final Logger log = LoggerFactory.getLogger(TradingPairController.class);

    private final TradingPairService tradingPairService;

    public TradingPairController(TradingPairService tradingPairService) {
        this.tradingPairService = tradingPairService;
    }

    /**
     * Lists all active spot trading pairs with TRADING status. Mapped to /pairs (routed via API
     * Gateway from /api/v1/trading/pairs).
     *
     * @return 200 OK with list of active pairs wrapped in ApiResponse envelope
     */
    @GetMapping("/pairs")
    public ResponseEntity<ApiResponse<List<TradingPairResponse>>> listActivePairs() {
        List<TradingPairResponse> pairs = tradingPairService.getActiveTradingPairs();
        return ResponseEntity.ok(ApiResponse.ok(pairs));
    }

    /**
     * Retrieves trading pair configuration and precision metadata for a single symbol. Mapped to
     * /pairs/{symbol} (routed via API Gateway from /api/v1/trading/pairs/{symbol}).
     *
     * @param symbol trading pair symbol (e.g. BTC_USDT, btc-usdt)
     * @return 200 OK with pair metadata wrapped in ApiResponse envelope
     */
    @GetMapping("/pairs/{symbol}")
    public ResponseEntity<ApiResponse<TradingPairResponse>> getTradingPair(
            @PathVariable String symbol) {
        TradingPairResponse pair = tradingPairService.getTradingPairBySymbol(symbol);
        return ResponseEntity.ok(ApiResponse.ok(pair));
    }
}
