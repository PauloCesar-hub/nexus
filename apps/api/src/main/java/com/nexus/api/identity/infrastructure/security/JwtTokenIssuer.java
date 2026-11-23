package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.identity.application.service.TokenIssuer;
import com.nexus.api.identity.domain.model.User;
import io.jsonwebtoken.Jwts;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

/**
 * Issues a signed (HS256) JWT access token.
 *
 * <p>Scope is deliberately narrow: no refresh token, no rotation, no
 * revocation list. Those need their own design (persistence for revocation
 * / reuse detection, likely Redis-backed) and are explicitly future work -
 * see the {@code TokenIssuer} port Javadoc and {@code AuthController}'s
 * {@code /auth/refresh} stub.
 */
@Component
public class JwtTokenIssuer implements TokenIssuer {

    private final SecretKey signingKey;
    private final Duration expiration;
    private final String issuer;
    private final String audience;

    public JwtTokenIssuer(JwtProperties properties) {
        this.signingKey = JwtSigningKeyFactory.signingKey(properties);
        this.expiration = Duration.ofMinutes(properties.expirationMinutes());
        this.issuer = properties.issuer();
        this.audience = properties.audience();
    }

    @Override
    public IssuedToken issueAccessToken(User user) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(expiration);

        // ADR-009: no personal data in the token (a JWT is only base64 - anyone
        // holding it can read it, and it would go stale on an email change);
        // algorithm pinned to HS256 instead of inferred from the key length.
        String token = Jwts.builder()
                .subject(user.id().toString())
                .issuer(issuer)
                .audience().add(audience).and()
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();

        return new IssuedToken(token, expiresAt);
    }
}
