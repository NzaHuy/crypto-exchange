package com.cryptoexchange.auth.repository;

import com.cryptoexchange.auth.domain.TwoFactorSecret;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Spring Data JPA repository for TwoFactorSecret entity operations. */
@Repository
public interface TwoFactorSecretRepository extends JpaRepository<TwoFactorSecret, UUID> {

    /**
     * Checks if an active (enabled = true) two-factor authentication secret exists for a user.
     *
     * @param userId user identifier
     * @return true if 2FA is active, false otherwise
     */
    boolean existsByUserIdAndEnabledTrue(UUID userId);

    /**
     * Retrieves two-factor authentication secret record for a user.
     *
     * @param userId user identifier
     * @return optional containing TwoFactorSecret if present
     */
    Optional<TwoFactorSecret> findByUserId(UUID userId);

    /**
     * Retrieves and pessimistically locks the two-factor secret row for a user to serialize TOTP
     * step replay checks.
     *
     * @param userId user identifier
     * @return optional containing the locked TwoFactorSecret if present
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM TwoFactorSecret s WHERE s.userId = :userId")
    Optional<TwoFactorSecret> findByUserIdForUpdate(@Param("userId") UUID userId);
}
