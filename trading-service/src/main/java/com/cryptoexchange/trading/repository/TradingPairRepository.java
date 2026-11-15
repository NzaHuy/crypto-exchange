package com.cryptoexchange.trading.repository;

import com.cryptoexchange.trading.domain.TradingPair;
import com.cryptoexchange.trading.domain.TradingPairStatus;
import java.util.List;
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
}
