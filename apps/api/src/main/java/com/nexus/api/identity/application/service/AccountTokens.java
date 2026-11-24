package com.nexus.api.identity.application.service;

import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.UserToken;
import com.nexus.api.identity.domain.repository.UserTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues and consumes single-use account tokens (ADR-019).
 *
 * <p>256 random bits, base64url (43 chars). Only SHA-256(token) is stored: a
 * fast hash is enough because the input has full entropy (no dictionary to
 * try), and it lets the lookup be an indexed equality.
 */
@Service
public class AccountTokens {

    private static final int TOKEN_BYTES = 32;
    private static final Pattern SHAPE = Pattern.compile("^[A-Za-z0-9_-]{43}$");

    private final UserTokenRepository repository;
    private final SecureRandom random = new SecureRandom();

    public AccountTokens(UserTokenRepository repository) {
        this.repository = repository;
    }

    /** Supersedes the user's pending tokens of that purpose; returns the raw token - for the e-mail only. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(UUID userId, TokenPurpose purpose) {
        repository.invalidatePending(userId, purpose);
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repository.save(UserToken.issue(userId, purpose, hash(raw)));
        return raw;
    }

    /**
     * Marks the token used and returns its user. Single-use under concurrency:
     * the conditional UPDATE lets exactly one caller win. Every failure is the
     * same {@link InvalidAccountTokenException}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID consume(String raw, TokenPurpose purpose) {
        if (raw == null || !SHAPE.matcher(raw).matches()) {
            throw new InvalidAccountTokenException();
        }
        UserToken token = repository.findByHash(hash(raw))
                .filter(t -> t.purpose() == purpose)
                .filter(t -> t.isUsable(Instant.now()))
                .orElseThrow(InvalidAccountTokenException::new);
        if (!repository.consume(token.id())) {
            throw new InvalidAccountTokenException();
        }
        return token.userId();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void invalidatePending(UUID userId, TokenPurpose purpose) {
        repository.invalidatePending(userId, purpose);
    }

    static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is mandatory in every JRE", impossible);
        }
    }
}
