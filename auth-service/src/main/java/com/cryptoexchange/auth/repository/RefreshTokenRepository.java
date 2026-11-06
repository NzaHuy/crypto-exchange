package com.cryptoexchange.auth.repository;

import com.cryptoexchange.auth.domain.RefreshToken;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Spring Data JPA repository for RefreshToken entity operations. */
@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHashAndRevokedFalse(String tokenHash);

    /**
     * Looks up a refresh token by SHA-256 hash without locking (for queries, audits, and
     * assertions).
     *
     * @param tokenHash SHA-256 hash of raw refresh token
     * @return Optional containing token if found (active or revoked)
     */
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Pessimistically locks the refresh token row (SELECT ... FOR UPDATE) during rotation. Prevents
     * concurrent race condition rotations where two requests present the same token simultaneously.
     *
     * @param tokenHash SHA-256 hash of raw refresh token
     * @return Optional containing locked token if found
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RefreshToken r WHERE r.tokenHash = :tokenHash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    /**
     * Revokes all active refresh tokens for the specified user upon compromise or reuse detection.
     *
     * @param userId user identifier
     * @return count of revoked tokens
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            "UPDATE RefreshToken r SET r.revoked = true WHERE r.userId = :userId AND r.revoked = false")
    int revokeAllByUserId(@Param("userId") UUID userId);
}
