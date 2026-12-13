package com.cryptoexchange.trading.repository;

import com.cryptoexchange.trading.domain.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Spring Data JPA repository for transactional outbox events. */
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Fetches a batch of PENDING outbox events ordered chronologically with row-level locking,
     * skipping rows already locked by concurrent relay workers.
     *
     * @param batchSize maximum number of events to lock and return
     * @return locked list of pending outbox events
     */
    @Query(
            value =
                    """
                    SELECT * FROM outbox_events
                    WHERE status = 'PENDING'
                    ORDER BY created_at ASC, id ASC
                    FOR UPDATE SKIP LOCKED
                    LIMIT :batchSize
                    """,
            nativeQuery = true)
    List<OutboxEvent> findPendingForUpdateSkipLocked(@Param("batchSize") int batchSize);
}
