package com.nexus.api.identity.infrastructure.security;

import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;

/**
 * Builds the HS256 signing key from {@code JwtProperties}, shared between
 * {@code JwtTokenIssuer} and {@code JwtTokenValidator} so the "is this
 * secret long enough" check and key derivation exist in exactly one place.
 */
final class JwtSigningKeyFactory {

    private JwtSigningKeyFactory() {
    }

    static SecretKey signingKey(JwtProperties properties) {
        byte[] secretBytes = properties.secret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            // HS256 needs a >= 256-bit key. Fail fast and loudly at startup
            // rather than issuing/accepting tokens signed with a weak key.
            throw new IllegalStateException(
                    "nexus.security.jwt.secret must be at least 32 bytes (256 bits) for HS256");
        }
        return Keys.hmacShaKeyFor(secretBytes);
    }
}
