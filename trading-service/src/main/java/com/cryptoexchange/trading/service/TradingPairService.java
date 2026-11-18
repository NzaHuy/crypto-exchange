package com.cryptoexchange.trading.service;

import com.cryptoexchange.common.enums.ErrorCode;
import com.cryptoexchange.common.exception.ResourceNotFoundException;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.TradingPairResponse;
import com.cryptoexchange.trading.repository.TradingPairRepository;
import com.cryptoexchange.trading.util.SymbolNormalizer;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Service orchestrating trading pair metadata queries. */
@Service
public class TradingPairService {

    private static final Logger log = LoggerFactory.getLogger(TradingPairService.class);

    private final TradingPairRepository tradingPairRepository;

    public TradingPairService(TradingPairRepository tradingPairRepository) {
        this.tradingPairRepository = tradingPairRepository;
    }

    /**
     * Retrieves all active spot trading pairs with TRADING status, ordered alphabetically by
     * symbol.
     *
     * @return list of active trading pair response DTOs
     */
    @Transactional(readOnly = true)
    public List<TradingPairResponse> getActiveTradingPairs() {
        log.debug("Querying active trading pairs with status TRADING");
        return tradingPairRepository
                .findByStatusOrderBySymbolAsc(TradingPairStatus.TRADING)
                .stream()
                .map(TradingPairResponse::from)
                .toList();
    }

    /**
     * Retrieves trading pair configuration and precision metadata by raw symbol input. Normalizes
     * the input symbol and searches repository for match in any status.
     *
     * @param rawSymbol unnormalized input symbol (e.g. "btc_usdt", "BTC-USDT")
     * @return trading pair response DTO
     * @throws ResourceNotFoundException if symbol format is invalid or pair does not exist
     */
    @Transactional(readOnly = true)
    public TradingPairResponse getTradingPairBySymbol(String rawSymbol) {
        String normalizedSymbol = SymbolNormalizer.normalize(rawSymbol);
        log.debug("Querying trading pair by normalized symbol: {}", normalizedSymbol);
        return tradingPairRepository
                .findBySymbol(normalizedSymbol)
                .map(TradingPairResponse::from)
                .orElseThrow(
                        () ->
                                new ResourceNotFoundException(
                                        ErrorCode.TRADING_PAIR_NOT_FOUND,
                                        "Trading pair not found: " + normalizedSymbol));
    }
}
