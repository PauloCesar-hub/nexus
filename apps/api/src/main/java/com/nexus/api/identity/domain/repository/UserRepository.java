package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.valueobject.Email;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository port owned by the domain layer. The Spring Data implementation
 * lives in {@code identity.infrastructure.persistence.UserRepositoryAdapter}
 * - nothing in {@code identity.domain} or {@code identity.application}
 * depends on Spring Data directly.
 */
public interface UserRepository {

    Optional<User> findById(UUID id);

    /** Batch load (one query) - for listings that show many users. */
    List<User> findAllById(Collection<UUID> ids);

    Optional<User> findByEmail(Email email);

    /** Locks the account until commit if the version read during authentication is still current. */
    boolean lockActiveVersion(UUID id, long version);

    /** Locks an active account until commit. Acquire before account tokens or memberships. */
    boolean lockActive(UUID id);

    boolean isActive(UUID id);

    boolean existsByEmail(Email email);

    User save(User user);

    void markEmailVerified(UUID userId);

    /** Sets the new hash and password_changed_at; bumps the version. */
    void changePasswordHash(UUID userId, String newHash);

    void deactivate(UUID userId);
}
