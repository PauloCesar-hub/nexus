package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.event.LoggedOut;
import com.nexus.api.identity.application.event.RefreshTokenReuseDetected;
import com.nexus.api.identity.domain.model.RefreshToken;
import com.nexus.api.identity.domain.repository.RefreshTokenRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refresh-token families: issue, rotate, revoke, detect reuse (ROADMAP 3.1,
 * ADR-020). All methods join the caller's transaction.
 *
 * <p>Failures are returned, not thrown: a detected reuse must REVOKE the
 * family and that write has to commit. Throwing would roll it back.
 */
@Service
public class RefreshTokens {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokens.class);

    private final RefreshTokenRepository repository;
    private final ApplicationEventPublisher eventPublisher;

    public RefreshTokens(RefreshTokenRepository repository, ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.eventPublisher = eventPublisher;
    }

    /** A new raw refresh token and when it expires. The raw value goes to the client only. */
    public record Issued(String token, Instant expiresAt) {

        @Override
        public String toString() {
            return "Issued[expiresAt=" + expiresAt + "]";   // never the secret
        }
    }

    /** A successful rotation: whose session it is, and its next token. */
    public record Rotation(UUID userId, UUID familyId, Issued next) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Issued startFamily(UUID userId) {
        String raw = OpaqueTokens.generate();
        RefreshToken saved = repository.save(RefreshToken.startFamily(userId, OpaqueTokens.sha256(raw)));
        return new Issued(raw, saved.expiresAt());
    }

    /**
     * Exchanges a live token for its successor. Empty for anything else:
     * unknown, malformed, expired or revoked tokens, and a token that was
     * ALREADY rotated. That last case is reuse - someone holds a copy of an
     * old token - so the whole family is revoked, including the legitimate
     * client's current token (OAuth 2.0 Security BCP, refresh token rotation).
     *
     * <p>Except within {@link RefreshToken#REUSE_GRACE} of the rotation: the same client's
     * concurrent refreshes (several BFF replicas, ADR-057) get another successor in the SAME
     * family - at most {@link RefreshToken#MAX_SUCCESSORS} in total. Revoked, expired or
     * outside the window: reuse, as before (ADR-020, amended 2026-11-26).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Rotation> rotate(String raw) {
        if (!OpaqueTokens.wellFormed(raw)) {
            return Optional.empty();
        }
        Optional<RefreshToken> found = findAfterLockingAccount(raw);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        RefreshToken token = found.get();
        Instant now = Instant.now();
        if (token.isRevoked() || token.isFamilyExpired(now)) {
            return Optional.empty();
        }
        // A rotated token remains evidence of reuse until its entire family expires.
        if (!token.isRotated() && token.isExpired(now)) {
            return Optional.empty();
        }
        if (token.isRotated() && token.isWithinReuseGrace(now) && !token.isExpired(now)
                && repository.countFamilyCreatedSince(token.familyId(), token.rotatedAt()) < RefreshToken.MAX_SUCCESSORS) {
            log.debug("refresh token of family {} exchanged again within the reuse grace", token.familyId());
            return Optional.of(issueSuccessor(token));
        }
        if (token.isRotated() || !repository.markRotated(token.id())) {
            int revoked = repository.revokeFamily(token.familyId());
            log.warn("refresh token reuse detected: family {} of user {} revoked ({} tokens)",
                    token.familyId(), token.userId(), revoked);
            eventPublisher.publishEvent(new RefreshTokenReuseDetected(token.userId(), token.familyId(), Instant.now()));
            return Optional.empty();
        }
        return Optional.of(issueSuccessor(token));
    }

    private Rotation issueSuccessor(RefreshToken token) {
        String nextRaw = OpaqueTokens.generate();
        RefreshToken next = repository.save(token.successor(OpaqueTokens.sha256(nextRaw)));
        return new Rotation(token.userId(), token.familyId(), new Issued(nextRaw, next.expiresAt()));
    }

    /** Logout: revokes the token's whole family. Unknown or malformed tokens are a silent no-op. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeFamilyOf(String raw) {
        if (OpaqueTokens.wellFormed(raw)) {
            findAfterLockingAccount(raw).ifPresent(t -> {
                if (repository.revokeFamily(t.familyId()) > 0) {   // a repeated logout is not a new event
                    eventPublisher.publishEvent(new LoggedOut(t.userId(), t.familyId(), Instant.now()));
                }
            });
        }
    }

    private Optional<RefreshToken> findAfterLockingAccount(String raw) {
        String hash = OpaqueTokens.sha256(raw);
        if (!repository.lockOwnerByHash(hash)) {
            return Optional.empty();
        }
        // A separate statement observes rotations committed while the account lock was pending.
        return repository.findByHash(hash);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeFamily(UUID familyId) {
        repository.revokeFamily(familyId);
    }

    /** Every session of the user: password change/reset, deactivation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeAll(UUID userId) {
        repository.revokeAllForUser(userId);
    }
}
