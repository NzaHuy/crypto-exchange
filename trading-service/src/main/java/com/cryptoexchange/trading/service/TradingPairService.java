package com.cryptoexchange.trading.service;

import com.cryptoexchange.trading.domain.TradingPairStatus;
import com.cryptoexchange.trading.dto.TradingPairResponse;
import com.cryptoexchange.trading.repository.TradingPairRepository;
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
}
