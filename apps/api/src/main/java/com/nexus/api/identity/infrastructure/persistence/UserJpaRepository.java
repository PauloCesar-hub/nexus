package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.valueobject.Email;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data interface - not exposed outside {@code identity.infrastructure};
 * {@code identity.application} depends only on
 * {@code identity.domain.repository.UserRepository}, implemented by
 * {@code UserRepositoryAdapter} below.
 */
public interface UserJpaRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(Email email);

    boolean existsByEmail(Email email);
}
