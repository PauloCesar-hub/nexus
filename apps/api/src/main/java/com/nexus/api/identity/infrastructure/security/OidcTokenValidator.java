package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.identity.application.service.ExternalIdentityAssertion;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;

/**
 * Verifies access tokens from the external OIDC provider (ADR-021):
 * RS256/ES256 only (enforced by {@link JwksKeyLocator}), key from the provider's JWKS, {@code iss} and {@code aud}
 * pinned, {@code exp} and {@code sub} required.
 */
final class OidcTokenValidator {

    private final JwtParser parser;

    OidcTokenValidator(OidcProperties properties) {
        this.parser = Jwts.parser()
                .keyLocator(new JwksKeyLocator(URI.create(properties.jwksUri()),
                        Duration.ofSeconds(properties.jwksRefreshCooldownSeconds()), Clock.systemUTC()))
                .requireIssuer(properties.issuer())
                .requireAudience(properties.audience())
                .clockSkewSeconds(properties.clockSkewSeconds())
                .build();
    }

    /** @throws JwtException if anything about the token is not trusted */
    ExternalIdentityAssertion verify(String rawToken) {
        Claims claims = parser.parseSignedClaims(rawToken).getPayload();
        if (claims.getExpiration() == null || claims.getSubject() == null || claims.getSubject().isBlank()) {
            throw new MalformedJwtException("exp and sub are required");
        }
        Object verified = claims.get("email_verified");
        boolean emailVerified = Boolean.TRUE.equals(verified) || "true".equals(verified);
        return new ExternalIdentityAssertion(claims.getIssuer(), claims.getSubject(),
                claims.get("email", String.class), emailVerified, claims.get("name", String.class));
    }
}
