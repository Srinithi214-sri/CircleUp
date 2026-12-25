package com.example.repository;

import com.example.model.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    // Atomic single-use revocation so concurrent refresh requests with the same token cannot both succeed.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE RefreshToken rt SET rt.revoked = true, rt.revokedAt = :now "
            + "WHERE rt.id = :id AND rt.revoked = false AND rt.expiresAt > :now")
    int markRevokedIfActive(@Param("id") UUID id, @Param("now") Instant now);
}
