package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.event.PasswordChanged;
import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.identity.domain.valueobject.PlainPassword;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** "Forgot password" flow (ROADMAP 2.8, ADR-019). */
@Service
public class PasswordResetService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final AccountTokens tokens;
    private final AccountEmails emails;
    private final RefreshTokens refreshTokens;
    private final LoginThrottle loginThrottle;
    private final ApplicationEventPublisher eventPublisher;

    public PasswordResetService(UserRepository userRepository, PasswordHasher passwordHasher, AccountTokens tokens,
                                AccountEmails emails, RefreshTokens refreshTokens, LoginThrottle loginThrottle,
                                ApplicationEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.tokens = tokens;
        this.emails = emails;
        this.refreshTokens = refreshTokens;
        this.loginThrottle = loginThrottle;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Same outcome for every input - known, unknown, malformed or deactivated
     * address: the caller always gets 202 and learns nothing. Only an active
     * account gets an e-mail. The mail goes out asynchronously after commit, so
     * SMTP latency does not leak either.
     */
    @Transactional
    public void requestReset(String rawEmail) {
        parse(rawEmail).flatMap(userRepository::findByEmail).filter(User::isActive)
                // Cooldown (ADR-023): repeated requests must not turn into a mail bomb.
                .filter(user -> !tokens.recentlyIssued(user.id(), TokenPurpose.PASSWORD_RESET))
                .ifPresent(user -> emails.passwordReset(user, tokens.issue(user.id(), TokenPurpose.PASSWORD_RESET)));
    }

    /**
     * A policy error must not burn the user's only link. That holds because the
     * whole method is one transaction - any failure rolls the consumption back
     * (a mutation test that consumes first still passes, by design); checking
     * the password first just skips the token lookup. Clicking the link proves
     * control of the inbox, so it also verifies the e-mail address.
     */
    @Transactional
    public void reset(String rawToken, String rawNewPassword) {
        PlainPassword newPassword = PlainPassword.forRegistration(rawNewPassword);
        UUID userId = tokens.consume(rawToken, TokenPurpose.PASSWORD_RESET);
        User user = userRepository.findById(userId).filter(User::isActive)
                .orElseThrow(InvalidAccountTokenException::new);
        userRepository.changePasswordHash(userId, passwordHasher.hash(newPassword.value()));
        userRepository.markEmailVerified(userId);
        tokens.invalidatePending(userId, TokenPurpose.PASSWORD_RESET);
        refreshTokens.revokeAll(userId);   // whoever knew the old password is logged out (ADR-020)
        eventPublisher.publishEvent(new PasswordChanged(userId, true, Instant.now()));
        loginThrottle.clear(user.email().value());   // the owner proved control of the inbox: unlock (ADR-023)
        emails.passwordChanged(user);
    }

    private static Optional<Email> parse(String rawEmail) {
        try {
            return Optional.of(Email.of(rawEmail));
        } catch (DomainValidationException malformed) {
            return Optional.empty();
        }
    }
}
