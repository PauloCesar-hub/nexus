package com.nexus.api.identity.application.query;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import com.nexus.api.shared.security.UnauthenticatedException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads the caller's profile from the database instead of from token claims
 * (ADR-009: no personal data in JWTs - and the data is never stale).
 *
 * <p>A valid token whose user no longer exists or was deactivated is treated
 * as unauthenticated (401). Known limitation: endpoints that only need the
 * user id do NOT re-check this, so a deactivated user keeps access to them
 * until the token expires (<= 60 min). Proper fix is revocation (jti
 * denylist) / short-lived tokens + refresh, ROADMAP Phase 2.
 */
@Service
public class CurrentUserQuery {

    private final UserRepository userRepository;

    public CurrentUserQuery(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public CurrentUser get(UUID userId) {
        User user = userRepository.findById(userId)
                .filter(User::isActive)
                .orElseThrow(UnauthenticatedException::new);
        return new CurrentUser(user.id(), user.email().value(), user.displayName(), user.isEmailVerified());
    }
}
