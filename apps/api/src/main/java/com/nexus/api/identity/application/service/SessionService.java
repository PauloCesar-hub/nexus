package com.nexus.api.identity.application.service;

import com.nexus.api.identity.application.service.LoginService.AuthenticatedSession;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.repository.UserRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code POST /auth/refresh} and {@code /auth/logout} (ROADMAP 3.1, ADR-020).
 * Both are public: the access token may already have expired, and the refresh
 * token itself is the credential.
 */
@Service
public class SessionService {

    private final RefreshTokens refreshTokens;
    private final UserRepository userRepository;
    private final TokenIssuer tokenIssuer;

    public SessionService(RefreshTokens refreshTokens, UserRepository userRepository, TokenIssuer tokenIssuer) {
        this.refreshTokens = refreshTokens;
        this.userRepository = userRepository;
        this.tokenIssuer = tokenIssuer;
    }

    /**
     * Empty = 401 for the caller. Returned, never thrown, so that the revocation
     * done on reuse (or for a deactivated user) commits.
     */
    @Transactional
    public Optional<AuthenticatedSession> refresh(String rawRefreshToken) {
        Optional<RefreshTokens.Rotation> rotated = refreshTokens.rotate(rawRefreshToken);
        if (rotated.isEmpty()) {
            return Optional.empty();
        }
        RefreshTokens.Rotation rotation = rotated.get();
        Optional<User> user = userRepository.findById(rotation.userId()).filter(User::isActive);
        if (user.isEmpty()) {
            refreshTokens.revokeFamily(rotation.familyId());   // deactivated since login: end the session
            return Optional.empty();
        }
        return Optional.of(AuthenticatedSession.of(user.get(), tokenIssuer.issueAccessToken(user.get()), rotation.next()));
    }

    /** Idempotent and silent: the answer never says whether the token existed. */
    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokens.revokeFamilyOf(rawRefreshToken);
    }
}
