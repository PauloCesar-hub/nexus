package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.valueobject.Email;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data interface - not exposed outside {@code identity.infrastructure};
 * {@code identity.application} depends only on
 * {@code identity.domain.repository.UserRepository}, implemented by
 * {@code UserRepositoryAdapter} below.
 */
public interface UserJpaRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(Email email);

    boolean existsByEmail(Email email);

    boolean existsByIdAndActiveTrue(UUID id);

    @Query(value = "SELECT id FROM users WHERE id = :id AND is_active FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lockActive(@Param("id") UUID id);

    @Query(value = "SELECT id FROM users WHERE id = :id AND version = :version AND is_active FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<UUID> lockActiveVersion(@Param("id") UUID id, @Param("version") long version);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE User u SET u.emailVerifiedAt = :now, u.updatedAt = :now, u.version = u.version + 1 "
            + "WHERE u.id = :id AND u.emailVerifiedAt IS NULL")
    int markEmailVerified(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE User u SET u.passwordHash = :hash, u.passwordChangedAt = :now, u.updatedAt = :now, "
            + "u.version = u.version + 1 WHERE u.id = :id")
    int changePasswordHash(@Param("id") UUID id, @Param("hash") String hash, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE User u SET u.active = false, u.updatedAt = :now, u.version = u.version + 1 WHERE u.id = :id")
    int deactivate(@Param("id") UUID id, @Param("now") Instant now);
}
