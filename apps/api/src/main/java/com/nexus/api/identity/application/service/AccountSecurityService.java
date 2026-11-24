package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.event.AccountDeactivated;
import com.nexus.api.identity.application.event.PasswordChanged;
import com.nexus.api.identity.domain.model.TokenPurpose;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.identity.domain.valueobject.PlainPassword;
import com.nexus.api.shared.security.UnauthenticatedException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authenticated account changes that require the CURRENT password: change
 * password, deactivate (ROADMAP 2.8, ADR-019). A stolen access token alone
 * must not be enough to lock the owner out.
 *
 * <p>Both revoke every refresh token of the user (ADR-020). Deactivation
 * also rejects subsequent uses of access tokens through the active-account check.
 */
@Service
public class AccountSecurityService {

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final AccountTokens tokens;
    private final AccountEmails emails;
    private final AccountDeactivationGuard deactivationGuard;
    private final RefreshTokens refreshTokens;
    private final ApplicationEventPublisher eventPublisher;

    public AccountSecurityService(UserRepository userRepository, PasswordHasher passwordHasher, AccountTokens tokens,
                                  AccountEmails emails, AccountDeactivationGuard deactivationGuard,
                                  RefreshTokens refreshTokens,
                                  ApplicationEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.tokens = tokens;
        this.emails = emails;
        this.deactivationGuard = deactivationGuard;
        this.refreshTokens = refreshTokens;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public void changePassword(UUID userId, String rawCurrentPassword, String rawNewPassword) {
        User user = activeUser(userId);
        validateAndLockAccount(user, rawCurrentPassword);
        PlainPassword newPassword = PlainPassword.forRegistration(rawNewPassword);
        userRepository.changePasswordHash(userId, passwordHasher.hash(newPassword.value()));
        tokens.invalidatePending(userId, TokenPurpose.PASSWORD_RESET);   // an old reset link must not undo this
        refreshTokens.revokeAll(userId);                                 // every other session must log in again
        eventPublisher.publishEvent(new PasswordChanged(userId, false, Instant.now()));
        emails.passwordChanged(user);
    }

    @Transactional
    public void deactivate(UUID userId, String rawCurrentPassword) {
        User user = activeUser(userId);
        validateAndLockAccount(user, rawCurrentPassword);
        if (deactivationGuard.blocksDeactivation(userId)) {
            throw new SoleOwnerException();
        }
        userRepository.deactivate(userId);
        refreshTokens.revokeAll(userId);
        eventPublisher.publishEvent(new AccountDeactivated(userId, Instant.now()));
        tokens.invalidatePending(userId, TokenPurpose.PASSWORD_RESET);
        tokens.invalidatePending(userId, TokenPurpose.EMAIL_VERIFICATION);
    }

    private User activeUser(UUID userId) {
        return userRepository.findById(userId).filter(User::isActive).orElseThrow(UnauthenticatedException::new);
    }

    private void validateAndLockAccount(User user, String rawCurrentPassword) {
        PlainPassword current = PlainPassword.forLogin(rawCurrentPassword);
        if (current.exceedsHashingLimit() || !passwordHasher.matches(current.value(), user.passwordHash())
                || !userRepository.lockActiveVersion(user.id(), user.version())) {
            throw new InvalidCurrentPasswordException();
        }
    }
}
