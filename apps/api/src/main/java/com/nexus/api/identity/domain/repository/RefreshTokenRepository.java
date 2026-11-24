package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.RefreshToken;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository {

    RefreshToken save(RefreshToken token);

    /**
     * SELECT ... FOR UPDATE: a concurrent refresh with the same token waits here
     * and then sees the committed rotation, so it is detected as reuse.
     */
    Optional<RefreshToken> lockByHash(String tokenHash);

    /** True only for the caller that flips rotated_at from null on a live token. */
    boolean markRotated(UUID tokenId);

    int revokeFamily(UUID familyId);

    int revokeAllForUser(UUID userId);
}
