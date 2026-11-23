package com.nexus.api.identity.application.service;

import com.nexus.api.shared.security.AuthenticatedPrincipal;

/**
 * Application-level port for validating an access token and recovering the
 * caller it was issued for. Implemented in
 * {@code identity.infrastructure.security} (JWT/HS256 today, matching
 * {@code TokenIssuer}).
 *
 * <p>Returns {@code shared.security.AuthenticatedPrincipal} rather than an
 * identity-internal type because the whole point of this port is to feed
 * {@code shared.security.JwtAuthenticationFilter}, which is deliberately
 * outside the identity module (see ADR-001: cross-context communication
 * happens through explicit application-layer interfaces).
 */
public interface TokenValidator {

    /**
     * @throws InvalidTokenException if the token is malformed, expired, or
     *                                fails signature verification
     */
    AuthenticatedPrincipal validate(String rawToken);
}
