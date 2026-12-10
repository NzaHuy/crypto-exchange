package com.cryptoexchange.auth.repository;

import com.cryptoexchange.auth.domain.TwoFactorChallenge;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Spring Data JPA repository for TwoFactorChallenge entity operations. */
@Repository
public interface TwoFactorChallengeRepository extends JpaRepository<TwoFactorChallenge, UUID> {

    /**
     * Retrieves and pessimistically locks a challenge row by its JWT ID to serialize concurrent
     * verification attempts and prevent replay races.
     *
     * @param jti temporary 2FA JWT ID
     * @return optional containing the locked TwoFactorChallenge
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM TwoFactorChallenge c WHERE c.jti = :jti")
    Optional<TwoFactorChallenge> findByJtiForUpdate(@Param("jti") String jti);

    /**
     * Bulk deletes all pending (unused) two-factor challenges associated with a user during
     * two-factor deactivation.
     *
     * @param userId user identifier
     */
    @Modifying
    @Query("DELETE FROM TwoFactorChallenge c WHERE c.userId = :userId AND c.used = false")
    void deleteByUserIdAndUsedFalse(@Param("userId") UUID userId);
}
