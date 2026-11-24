package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.UserToken;
import com.nexus.api.identity.domain.repository.UserTokenRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class UserTokenRepositoryAdapter implements UserTokenRepository {

    private final UserTokenJpaRepository jpaRepository;

    public UserTokenRepositoryAdapter(UserTokenJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public UserToken save(UserToken token) {
        return jpaRepository.saveAndFlush(token);
    }

    @Override
    public Optional<UserToken> findByHash(String tokenHash) {
        return jpaRepository.findByHash(tokenHash);
    }

    @Override
    public int invalidatePending(UUID userId, TokenPurpose purpose) {
        return jpaRepository.invalidatePending(userId, purpose, Instant.now());
    }

    @Override
    public boolean issuedSince(UUID userId, TokenPurpose purpose, Instant since) {
        return jpaRepository.issuedSince(userId, purpose.name(), since);
    }

    @Override
    public boolean consume(UUID tokenId) {
        return jpaRepository.consume(tokenId, Instant.now()) == 1;
    }
}
