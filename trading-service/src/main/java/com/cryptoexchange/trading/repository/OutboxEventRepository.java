package com.cryptoexchange.trading.repository;

import com.cryptoexchange.trading.domain.OutboxEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data JPA repository for transactional outbox events. */
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {}
