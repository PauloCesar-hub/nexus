package com.nexus.api.identity.infrastructure.security;

import com.nexus.api.identity.application.service.InvalidTokenException;
import com.nexus.api.identity.application.service.TokenValidator;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

@Component
public class JwtTokenValidator implements TokenValidator {

    private final SecretKey signingKey;

    public JwtTokenValidator(JwtProperties properties) {
        this.signingKey = JwtSigningKeyFactory.signingKey(properties);
    }

    @Override
    public AuthenticatedPrincipal validate(String rawToken) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .build()
                    .parseSignedClaims(rawToken)
                    .getPayload();

            UUID userId = UUID.fromString(claims.getSubject());
            String email = claims.get("email", String.class);
            String displayName = claims.get("displayName", String.class);

            return new AuthenticatedPrincipal(userId, email, displayName);
        } catch (JwtException | IllegalArgumentException malformedOrExpiredOrTampered) {
            // JwtException covers expired/tampered/malformed; IllegalArgumentException
            // covers a syntactically-valid-but-non-UUID subject claim. Both mean
            // "this token cannot be trusted" - collapsed into one exception type
            // deliberately, same reasoning as InvalidCredentialsException: don't
            // hand a caller a way to distinguish "expired" from "tampered" from
            // "malformed" at this layer.
            throw new InvalidTokenException(malformedOrExpiredOrTampered);
        }
    }
}
