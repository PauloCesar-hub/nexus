package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.InvalidTokenException;
import com.nexus.api.shared.security.TokenValidator;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.time.Instant;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

/**
 * Validates access tokens issued by {@link JwtTokenIssuer} (ADR-009). A token
 * is accepted only if ALL of these hold:
 * <ul>
 *   <li>HMAC signature valid for our key, and the header says {@code HS256}
 *       (no algorithm inferred from key length, no other HMAC size, no
 *       unsigned tokens);</li>
 *   <li>{@code iss} and {@code aud} are ours;</li>
 *   <li>{@code exp} and {@code iat} are present - jjwt treats a missing
 *       {@code exp} as "never expires" - with {@code clockSkewSeconds} of
 *       tolerance, and {@code iat} is not in the future;</li>
 *   <li>{@code jti} is present and {@code sub} is a UUID.</li>
 * </ul>
 * Every failure is the same {@link InvalidTokenException}: callers must not
 * learn which check failed (expired vs tampered vs foreign).
 */
@Component
public class JwtTokenValidator implements TokenValidator {

    private static final String PINNED_ALGORITHM = "HS256";

    private final SecretKey signingKey;
    private final String issuer;
    private final String audience;
    private final long clockSkewSeconds;

    public JwtTokenValidator(JwtProperties properties) {
        this.signingKey = JwtSigningKeyFactory.signingKey(properties);
        this.issuer = properties.issuer();
        this.audience = properties.audience();
        this.clockSkewSeconds = properties.clockSkewSeconds();
    }

    @Override
    public AuthenticatedPrincipal validate(String rawToken) {
        try {
            Jws<Claims> jws = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(issuer)
                    .requireAudience(audience)
                    .clockSkewSeconds(clockSkewSeconds)
                    .build()
                    .parseSignedClaims(rawToken);

            if (!PINNED_ALGORITHM.equals(jws.getHeader().getAlgorithm())) {
                throw new JwtException("unexpected algorithm");
            }
            Claims claims = jws.getPayload();
            if (claims.getExpiration() == null || claims.getIssuedAt() == null || claims.getId() == null) {
                throw new JwtException("missing exp, iat or jti");
            }
            if (claims.getIssuedAt().toInstant().isAfter(Instant.now().plusSeconds(clockSkewSeconds))) {
                throw new JwtException("issued in the future");
            }
            if (claims.getSubject() == null) {
                // UUID.fromString(null) is an NPE, which used to escape as a 500.
                throw new JwtException("missing subject");
            }
            return new AuthenticatedPrincipal(UUID.fromString(claims.getSubject()));
        } catch (JwtException | IllegalArgumentException untrusted) {
            // JwtException: signature/format/claims; IllegalArgumentException: non-UUID subject.
            throw new InvalidTokenException(untrusted);
        }
    }
}
