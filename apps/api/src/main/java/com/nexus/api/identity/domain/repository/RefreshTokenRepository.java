package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.RefreshToken;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository {

    RefreshToken save(RefreshToken token);

    /** Locks the account row before reading or changing any of its refresh tokens. */
    boolean lockOwnerByHash(String tokenHash);

    Optional<RefreshToken> findByHash(String tokenHash);

    /** True only for the caller that flips rotated_at from null on a live token. */
    boolean markRotated(UUID tokenId);

    int revokeFamily(UUID familyId);

    int revokeAllForUser(UUID userId);
}
