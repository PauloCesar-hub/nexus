package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.RefreshToken;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenJpaRepository extends JpaRepository<RefreshToken, UUID> {

    @Query(value = """
            SELECT u.id FROM users u
            JOIN refresh_tokens t ON t.user_id = u.id
            WHERE t.token_hash = :hash
            FOR NO KEY UPDATE OF u
            """, nativeQuery = true)
    Optional<UUID> lockOwnerByHash(@Param("hash") String hash);

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.rotatedAt = :now WHERE t.id = :id AND t.rotatedAt IS NULL "
            + "AND t.revokedAt IS NULL")
    int markRotated(@Param("id") UUID id, @Param("now") Instant now);

    @Query("SELECT count(t) FROM RefreshToken t WHERE t.familyId = :familyId AND t.createdAt >= :since")
    int countFamilyCreatedSince(@Param("familyId") UUID familyId, @Param("since") Instant since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now WHERE t.familyId = :familyId AND t.revokedAt IS NULL")
    int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now WHERE t.userId = :userId AND t.revokedAt IS NULL")
    int revokeAllForUser(@Param("userId") UUID userId, @Param("now") Instant now);
}
