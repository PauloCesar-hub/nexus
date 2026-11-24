package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.UserToken;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserTokenJpaRepository extends JpaRepository<UserToken, UUID> {

    @Query("select t from UserToken t where t.tokenHash = :hash")
    Optional<UserToken> findByHash(@Param("hash") String hash);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE UserToken t SET t.usedAt = :now WHERE t.userId = :userId AND t.purpose = :purpose "
            + "AND t.usedAt IS NULL")
    int invalidatePending(@Param("userId") UUID userId, @Param("purpose") TokenPurpose purpose,
                          @Param("now") Instant now);

    String ISSUED_SINCE = """
            SELECT EXISTS (
                SELECT 1 FROM user_tokens
                WHERE user_id = :userId AND purpose = :purpose AND created_at > :since
            )
            """;

    @Query(value = ISSUED_SINCE, nativeQuery = true)
    boolean issuedSince(@Param("userId") UUID userId, @Param("purpose") String purpose,
                        @Param("since") Instant since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE UserToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL AND t.expiresAt > :now")
    int consume(@Param("id") UUID id, @Param("now") Instant now);
}
