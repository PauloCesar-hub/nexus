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

    @Query("select count(t) > 0 from UserToken t where t.userId = :userId and t.purpose = :purpose "
            + "and t.createdAt > :since")
    boolean issuedSince(@Param("userId") UUID userId, @Param("purpose") TokenPurpose purpose,
                        @Param("since") Instant since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE UserToken t SET t.usedAt = :now WHERE t.id = :id AND t.usedAt IS NULL")
    int consume(@Param("id") UUID id, @Param("now") Instant now);
}
