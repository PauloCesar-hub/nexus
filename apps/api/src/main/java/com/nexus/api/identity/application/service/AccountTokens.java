package com.nexus.api.identity.application.service;

import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.UserToken;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.repository.UserTokenRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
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
    private final UserRepository users;

    public AccountTokens(UserTokenRepository repository, UserRepository users) {
        this.repository = repository;
        this.users = users;
    }

    /** Supersedes the user's pending tokens of that purpose; returns the raw token - for the e-mail only. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(UUID userId, TokenPurpose purpose) {
        return replacePending(userId, purpose);
    }

    /** Checks the cooldown and issues in one transaction under the account lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> issueIfDue(UUID userId, TokenPurpose purpose) {
        if (!users.lockActive(userId) || repository.issuedSince(userId, purpose, Instant.now().minus(MAIL_COOLDOWN))) {
            return Optional.empty();
        }
        return Optional.of(replacePending(userId, purpose));
    }

    private String replacePending(UUID userId, TokenPurpose purpose) {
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
        // Resolve the account from the token first, then acquire locks in account -> token order.
        if (!users.lockActive(token.userId()) || !repository.consume(token.id())) {
            throw new InvalidAccountTokenException();
        }
        return token.userId();
    }

    /** Mail cooldown (ADR-023): one e-mail per purpose and user per this period, whatever the requests. */
    static final Duration MAIL_COOLDOWN = Duration.ofSeconds(60);

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidatePending(UUID userId, TokenPurpose purpose) {
        repository.invalidatePending(userId, purpose);
    }
}
