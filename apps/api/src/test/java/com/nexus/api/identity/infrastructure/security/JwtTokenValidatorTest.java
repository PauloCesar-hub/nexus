package com.nexus.api.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.identity.application.service.InvalidTokenException;
import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import io.jsonwebtoken.Jwts;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;

class JwtTokenValidatorTest {

    private static final JwtProperties PROPERTIES =
            new JwtProperties("test-secret-that-is-at-least-32-bytes-long!!", 60);

    private final JwtTokenIssuer issuer = new JwtTokenIssuer(PROPERTIES);
    private final JwtTokenValidator validator = new JwtTokenValidator(PROPERTIES);

    @Test
    void roundTripsAValidToken() {
        User user = User.register(Email.of("paulo@example.com"), "hashed-value", "Paulo");

        String token = issuer.issueAccessToken(user).token();
        AuthenticatedPrincipal principal = validator.validate(token);

        assertThat(principal.userId()).isEqualTo(user.id());
        assertThat(principal.email()).isEqualTo("paulo@example.com");
        assertThat(principal.displayName()).isEqualTo("Paulo");
    }

    @Test
    void rejectsAnExpiredToken() {
        Instant past = Instant.now().minusSeconds(3600);
        String expiredToken = Jwts.builder()
                .subject(java.util.UUID.randomUUID().toString())
                .claim("email", "expired@example.com")
                .claim("displayName", "Expired")
                .issuedAt(Date.from(past.minusSeconds(60)))
                .expiration(Date.from(past))
                .signWith(JwtSigningKeyFactory.signingKey(PROPERTIES))
                .compact();

        assertThatThrownBy(() -> validator.validate(expiredToken)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rejectsATamperedToken() {
        User user = User.register(Email.of("paulo@example.com"), "hashed-value", "Paulo");
        String token = issuer.issueAccessToken(user).token();
        // Flip the FIRST signature character, not the last: the last base64url char of a
        // 32-byte HS256 signature carries 2 padding bits that decoders ignore, so swapping
        // e.g. 'b' -> 'a' there can yield identical bytes and a still-valid token (flaky).
        int sigStart = token.lastIndexOf('.') + 1;
        char original = token.charAt(sigStart);
        String tampered = token.substring(0, sigStart) + (original == 'A' ? 'B' : 'A') + token.substring(sigStart + 1);

        assertThatThrownBy(() -> validator.validate(tampered)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rejectsAMalformedToken() {
        assertThatThrownBy(() -> validator.validate("this-is-not-a-jwt"))
                .isInstanceOf(InvalidTokenException.class);
    }
}
