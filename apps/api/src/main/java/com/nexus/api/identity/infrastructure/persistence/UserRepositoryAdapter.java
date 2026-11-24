package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.application.service.EmailAlreadyInUseException;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepositoryAdapter implements UserRepository {

    private final UserJpaRepository jpaRepository;

    public UserRepositoryAdapter(UserJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public List<User> findAllById(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : jpaRepository.findAllById(ids);
    }

    @Override
    public Optional<User> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public Optional<User> findByEmail(Email email) {
        return jpaRepository.findByEmail(email);
    }

    @Override
    public boolean lockActiveVersion(UUID id, long version) {
        return jpaRepository.lockActiveVersion(id, version).isPresent();
    }

    @Override
    public boolean lockActive(UUID id) {
        return jpaRepository.lockActive(id).isPresent();
    }

    @Override
    public boolean isActive(UUID id) {
        return jpaRepository.existsByIdAndActiveTrue(id);
    }

    @Override
    public boolean existsByEmail(Email email) {
        return jpaRepository.existsByEmail(email);
    }

    /**
     * Flushes so a concurrent duplicate surfaces HERE, as the same exception
     * the service's pre-check throws (409), not at commit as a 500.
     * See {@link UniqueConstraints}.
     */
    @Override
    public User save(User user) {
        try {
            return jpaRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_users_email")) {
                throw new EmailAlreadyInUseException(user.email().value());
            }
            throw ex;
        }
    }

    @Override
    public void markEmailVerified(UUID userId) {
        jpaRepository.markEmailVerified(userId, Instant.now());
    }

    @Override
    public void changePasswordHash(UUID userId, String newHash) {
        jpaRepository.changePasswordHash(userId, newHash, Instant.now());
    }

    @Override
    public void deactivate(UUID userId) {
        jpaRepository.deactivate(userId, Instant.now());
    }
}
