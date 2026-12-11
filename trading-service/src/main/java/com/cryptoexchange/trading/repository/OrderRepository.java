package com.cryptoexchange.trading.repository;

import com.cryptoexchange.trading.domain.OrderEntity;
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
}
