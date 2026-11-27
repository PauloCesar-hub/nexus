package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.RefreshToken;
import com.nexus.api.identity.domain.repository.RefreshTokenRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class RefreshTokenRepositoryAdapter implements RefreshTokenRepository {

    private final RefreshTokenJpaRepository jpaRepository;

    public RefreshTokenRepositoryAdapter(RefreshTokenJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public RefreshToken save(RefreshToken token) {
        return jpaRepository.saveAndFlush(token);
    }

    @Override
    public boolean lockOwnerByHash(String tokenHash) {
        return jpaRepository.lockOwnerByHash(tokenHash).isPresent();
    }

    @Override
    public Optional<RefreshToken> findByHash(String tokenHash) {
        return jpaRepository.findByTokenHash(tokenHash);
    }

    @Override
    public boolean markRotated(UUID tokenId) {
        return jpaRepository.markRotated(tokenId, Instant.now()) == 1;
    }

    @Override
    public int countFamilyCreatedSince(UUID familyId, Instant since) {
        return jpaRepository.countFamilyCreatedSince(familyId, since);
    }

    @Override
    public int revokeFamily(UUID familyId) {
        return jpaRepository.revokeFamily(familyId, Instant.now());
    }

    @Override
    public int revokeAllForUser(UUID userId) {
        return jpaRepository.revokeAllForUser(userId, Instant.now());
    }
}
