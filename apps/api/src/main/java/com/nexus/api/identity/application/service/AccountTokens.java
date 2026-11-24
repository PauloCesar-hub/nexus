package com.nexus.api.identity.application.service;

import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.UserToken;
import com.nexus.api.identity.domain.repository.UserTokenRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues and consumes single-use account tokens (ADR-019).
 *
 * <p>Secrets come from {@link OpaqueTokens}: 256 random bits, only the
 * SHA-256 is stored, looked up by indexed equality.
 */
@Service
public class AccountTokens {

    private final UserTokenRepository repository;

    public AccountTokens(UserTokenRepository repository) {
        this.repository = repository;
    }

    /** Supersedes the user's pending tokens of that purpose; returns the raw token - for the e-mail only. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(UUID userId, TokenPurpose purpose) {
        repository.invalidatePending(userId, purpose);
        String raw = OpaqueTokens.generate();
        repository.save(UserToken.issue(userId, purpose, OpaqueTokens.sha256(raw)));
        return raw;
    }

    /**
     * Marks the token used and returns its user. Single-use under concurrency:
     * the conditional UPDATE lets exactly one caller win. Every failure is the
     * same {@link InvalidAccountTokenException}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID consume(String raw, TokenPurpose purpose) {
        if (!OpaqueTokens.wellFormed(raw)) {
            throw new InvalidAccountTokenException();
        }
        UserToken token = repository.findByHash(OpaqueTokens.sha256(raw))
                .filter(t -> t.purpose() == purpose)
                .filter(t -> t.isUsable(Instant.now()))
                .orElseThrow(InvalidAccountTokenException::new);
        if (!repository.consume(token.id())) {
            throw new InvalidAccountTokenException();
        }
        return token.userId();
    }

    /** Mail cooldown (ADR-023): one e-mail per purpose and user per this period, whatever the requests. */
    static final Duration MAIL_COOLDOWN = Duration.ofSeconds(60);

    /** True if a token of that purpose went out to this user within {@link #MAIL_COOLDOWN}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recentlyIssued(UUID userId, TokenPurpose purpose) {
        return repository.issuedSince(userId, purpose, Instant.now().minus(MAIL_COOLDOWN));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidatePending(UUID userId, TokenPurpose purpose) {
        repository.invalidatePending(userId, purpose);
    }
}
