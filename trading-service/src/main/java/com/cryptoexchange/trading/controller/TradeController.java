package com.cryptoexchange.trading.controller;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.BusinessException;
import com.cryptoexchange.common.response.ApiResponse;
import com.cryptoexchange.trading.dto.TradeResponse;
import com.cryptoexchange.trading.service.TradeQueryService;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TradeController {

    private final TradeQueryService tradeQueryService;

    public TradeController(TradeQueryService tradeQueryService) {
        this.tradeQueryService = tradeQueryService;
    }

    @GetMapping("/trades")
    public ApiResponse<List<TradeResponse>> getHistory(
            @AuthenticationPrincipal UUID userId,
            @RequestParam MultiValueMap<String, String> parameters) {
        return tradeQueryService.getHistory(
                userId,
                singleParameter(parameters, "symbol"),
                singleParameter(parameters, "cursor"),
                singleParameter(parameters, "limit"));
    }

    private static String singleParameter(MultiValueMap<String, String> parameters, String name) {
        List<String> values = parameters.get(name);
        if (values == null) {
            return null;
        }
        if (values.size() != 1) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "Repeated parameter: " + name);
        }
        return values.getFirst();
    }
}
