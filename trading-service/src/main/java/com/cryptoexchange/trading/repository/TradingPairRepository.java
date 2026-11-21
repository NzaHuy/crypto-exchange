package com.cryptoexchange.trading.repository;

import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Spring Data JPA repository for TradingPair entities. */
@Repository
public interface TradingPairRepository extends JpaRepository<TradingPair, UUID> {

    /**
     * Retrieves all trading pairs matching a status ordered deterministically by symbol ascending.
     *
     * @param status status filter (e.g. TRADING)
     * @return list of matching trading pairs
     */
    List<TradingPair> findByStatusOrderBySymbolAsc(TradingPairStatus status);

    /**
     * Retrieves a trading pair configuration by its canonical symbol.
     *
     * @param symbol canonical trading pair symbol (e.g. BTC_USDT)
     * @return Optional containing matching trading pair if found, or empty
     */
    Optional<TradingPair> findBySymbol(String symbol);
}
