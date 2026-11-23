package com.nexus.api.shared.security;

/**
 * Port for validating an access token and recovering the caller it was
 * issued for. DEFINED here, in the shared kernel, because its consumer is
 * {@link JwtAuthenticationFilter}; IMPLEMENTED by the identity context
 * ({@code identity.infrastructure.security.JwtTokenValidator}).
 *
 * <p>Dependency direction is identity -> shared, never shared -> identity
 * (ROADMAP 1.8, enforced by {@code architecture.LayeringArchitectureTest}).
 * Swapping the token technology (e.g. OAuth2/OIDC in Phase 3) means a new
 * implementation, not a change here.
 */
public interface TokenValidator {

    /**
     * @throws InvalidTokenException if the token is malformed, expired, or
     *                                fails signature verification
     */
    AuthenticatedPrincipal validate(String rawToken);
}
