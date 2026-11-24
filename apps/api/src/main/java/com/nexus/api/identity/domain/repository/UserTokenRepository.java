package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.UserToken;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserTokenRepository {

    UserToken save(UserToken token);

    Optional<UserToken> findByHash(String tokenHash);

    /** Marks every pending token of that user and purpose as used (a new one supersedes them). */
    int invalidatePending(UUID userId, TokenPurpose purpose);

    /** Was a token of that purpose issued to the user after {@code since}? (mail cooldown, ADR-023) */
    boolean issuedSince(UUID userId, TokenPurpose purpose, Instant since);

    /** Single-use guarantee: true only for the ONE caller that flips used_at from null. */
    boolean consume(UUID tokenId);
}
