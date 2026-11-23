package com.nexus.api.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.identity.domain.model.User;
import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.InvalidTokenException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.MacAlgorithm;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

/** ROADMAP 1.9 / ADR-009: what the validator must accept and refuse. */
class JwtTokenValidatorTest {

    /** 52 bytes: Keys.hmacShaKeyFor would pick HS384 for this - the Phase 0 finding. */
    private static final JwtProperties PROPERTIES =
            new JwtProperties("test-secret-that-is-at-least-32-bytes-long-and-more!", 60);

    private static final SecretKey KEY = JwtSigningKeyFactory.signingKey(PROPERTIES);

    private final JwtTokenIssuer issuer = new JwtTokenIssuer(PROPERTIES);
    private final JwtTokenValidator validator = new JwtTokenValidator(PROPERTIES);

    // --- issued tokens

    @Test
    void roundTripsAnIssuedToken() {
        User user = user();
        AuthenticatedPrincipal principal = validator.validate(issuer.issueAccessToken(user).token());
        assertThat(principal.userId()).isEqualTo(user.id());
    }

    @Test
    void issuedTokenIsPinnedToHs256RegardlessOfKeyLength() {
        assertThat(header(issuer.issueAccessToken(user()).token())).contains("\"alg\":\"HS256\"");
    }

    @Test
    void issuedTokenCarriesNoPersonalData() {
        String payload = payload(issuer.issueAccessToken(user()).token());
        assertThat(payload).doesNotContain("paulo@example.com").doesNotContain("Paulo")
                .doesNotContain("\"email\"").doesNotContain("displayName");
    }

    @Test
    void issuedTokenHasIssuerAudienceAndAUniqueId() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            String payload = payload(issuer.issueAccessToken(user()).token());
            assertThat(payload).contains("\"iss\":\"nexus-api\"").contains("\"aud\":").contains("nexus-api");
            ids.add(payload.replaceAll(".*\"jti\":\"([^\"]+)\".*", "$1"));
        }
        assertThat(ids).hasSize(5);
    }

    // --- forged / non-conforming tokens

    @Test
    void rejectsAnotherHmacAlgorithmEvenWithTheRightKey() {
        assertRejected(forge(b -> b, Jwts.SIG.HS384));
    }

    @Test
    void rejectsWrongIssuer() {
        assertRejected(forge(b -> b.issuer("someone-else"), Jwts.SIG.HS256));
    }

    @Test
    void rejectsWrongAudience() {
        // Replace (not add): per RFC 7519 a token listing several audiences that
        // include ours IS valid for us - that case is covered just below.
        assertRejected(forge(b -> b.audience().clear().add("another-service").and(), Jwts.SIG.HS256));
    }

    @Test
    void acceptsMultiAudienceTokenThatIncludesUs() {
        String token = forge(b -> b.audience().add("another-service").and(), Jwts.SIG.HS256);
        assertThat(validator.validate(token).userId()).isNotNull();
    }

    @Test
    void rejectsTokenWithoutExpiration() {
        // jjwt accepts a token without exp as "never expires"; we must not.
        assertRejected(forge(b -> b.expiration(null), Jwts.SIG.HS256));
    }

    @Test
    void rejectsTokenWithoutId() {
        assertRejected(forge(b -> b.id(null), Jwts.SIG.HS256));
    }

    @Test
    void rejectsTokenIssuedInTheFuture() {
        Instant future = Instant.now().plusSeconds(600);
        assertRejected(forge(b -> b.issuedAt(Date.from(future)).expiration(Date.from(future.plusSeconds(60))),
                Jwts.SIG.HS256));
    }

    @Test
    void rejectsTokenWithoutSubject() {
        assertRejected(forge(b -> b.subject(null), Jwts.SIG.HS256));
    }

    @Test
    void rejectsAnExpiredToken() {
        Instant past = Instant.now().minusSeconds(3600);
        assertRejected(forge(b -> b.issuedAt(Date.from(past.minusSeconds(60))).expiration(Date.from(past)),
                Jwts.SIG.HS256));
    }

    @Test
    void toleratesSmallClockSkewOnExpiration() {
        Instant justExpired = Instant.now().minusSeconds(10);   // within the 30 s skew
        String token = forge(b -> b.issuedAt(Date.from(justExpired.minusSeconds(60)))
                .expiration(Date.from(justExpired)), Jwts.SIG.HS256);
        assertThat(validator.validate(token).userId()).isNotNull();
    }

    @Test
    void rejectsATamperedToken() {
        String token = issuer.issueAccessToken(user()).token();
        // Flip the FIRST signature character (the last one carries ignored padding bits).
        int sigStart = token.lastIndexOf('.') + 1;
        char original = token.charAt(sigStart);
        assertRejected(token.substring(0, sigStart) + (original == 'A' ? 'B' : 'A') + token.substring(sigStart + 1));
    }

    @Test
    void rejectsAMalformedToken() {
        assertRejected("this-is-not-a-jwt");
    }

    @Test
    void rejectsUnsignedToken() {
        String unsigned = Jwts.builder().subject(UUID.randomUUID().toString()).compact();
        assertRejected(unsigned);
    }

    // --- helpers

    /** A fully valid token, then {@code tweak} breaks exactly one thing. */
    private static String forge(UnaryOperator<JwtBuilder> tweak, MacAlgorithm alg) {
        Instant now = Instant.now();
        JwtBuilder builder = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuer("nexus-api")
                .audience().add("nexus-api").and()
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(300)));
        return tweak.apply(builder).signWith(KEY, alg).compact();
    }

    private void assertRejected(String token) {
        assertThatThrownBy(() -> validator.validate(token)).isInstanceOf(InvalidTokenException.class);
    }

    private static User user() {
        return User.register(Email.of("paulo@example.com"), "hashed-value", "Paulo");
    }

    private static String header(String token) {
        return decode(token.split("\\.")[0]);
    }

    private static String payload(String token) {
        return decode(token.split("\\.")[1]);
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }
}
