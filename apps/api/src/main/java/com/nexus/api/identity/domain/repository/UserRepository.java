package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.valueobject.Email;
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

    Optional<User> findByEmail(Email email);

    boolean existsByEmail(Email email);

    User save(User user);
}
