package com.nexus.api.identity.application.service;

import com.nexus.api.identity.domain.model.User;
import java.time.Instant;

/**
 * Application-level port for issuing access tokens. Implemented in
 * {@code identity.infrastructure.security} (JWT/HS256 today).
 *
 * <p>Deliberately narrow: only issues an access token. Refresh token
 * issuance, rotation, and reuse detection (project brief, section 9) are
 * not part of this port yet - {@code POST /auth/refresh} is a stub until
 * that's designed as its own piece of work.
 */
public interface TokenIssuer {

    IssuedToken issueAccessToken(User user);

    record IssuedToken(String token, Instant expiresAt) {
    }
}
