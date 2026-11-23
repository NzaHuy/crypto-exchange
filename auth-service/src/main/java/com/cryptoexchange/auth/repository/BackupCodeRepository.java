package com.cryptoexchange.auth.repository;

import com.cryptoexchange.auth.domain.BackupCode;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Spring Data JPA repository for BackupCode entity operations. */
@Repository
public interface BackupCodeRepository extends JpaRepository<BackupCode, UUID> {

    /**
     * Bulk deletes all backup codes associated with a user, executing a single SQL DELETE statement
     * to cleanly replace unverified codes during re-setup.
     *
     * @param userId user identifier
     */
    @Modifying
    @Query("DELETE FROM BackupCode b WHERE b.userId = :userId")
    void deleteByUserId(@Param("userId") UUID userId);

    /**
     * Retrieves all active, unconsumed backup codes for a given user.
     *
     * @param userId user identifier
     * @return list of active backup codes
     */
    List<BackupCode> findByUserIdAndUsedFalse(UUID userId);

    /**
     * Counts unconsumed backup codes for a given user.
     *
     * @param userId user identifier
     * @return count of active backup codes
     */
    long countByUserIdAndUsedFalse(UUID userId);

    /**
     * Counts total backup codes for a given user.
     *
     * @param userId user identifier
     * @return count of total backup codes
     */
    long countByUserId(UUID userId);
}
