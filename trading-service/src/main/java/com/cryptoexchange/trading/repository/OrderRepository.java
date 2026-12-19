package com.cryptoexchange.trading.repository;

import com.cryptoexchange.common.enums.OrderStatus;
import com.cryptoexchange.trading.domain.OrderEntity;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data JPA repository for persisted spot trading orders. */
public interface OrderRepository extends JpaRepository<OrderEntity, UUID> {

    /**
     * Checks whether the given user already has an order with the specified clientOrderId.
     *
     * @param userId owner user UUID
     * @param clientOrderId client-supplied unique order identifier
     * @return true if a matching order already exists
     */
    boolean existsByUserIdAndClientOrderId(UUID userId, String clientOrderId);

    /**
     * Finds all orders belonging to a user for a specific symbol whose status is in {@code
     * statuses}.
     *
     * @param userId owner user UUID
     * @param symbol canonical trading pair symbol
     * @param statuses target order statuses
     * @return matching order entities
     */
    List<OrderEntity> findByUserIdAndSymbolAndStatusIn(
            UUID userId, String symbol, Collection<OrderStatus> statuses);
}
