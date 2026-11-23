package com.nexus.api.identity.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Access-token settings (ADR-009). Only {@code secret} must be supplied; the
 * rest have safe defaults.
 *
 * @param secret            HMAC key material, >= 32 bytes. From env
 *                          {@code NEXUS_JWT_SECRET}; values starting with
 *                          {@value JwtSecretGuard#DEV_SECRET_PREFIX} are refused
 *                          outside dev/test (see {@link JwtSecretGuard}).
 * @param expirationMinutes access-token lifetime
 * @param issuer            {@code iss} written and required
 * @param audience          {@code aud} written and required
 * @param clockSkewSeconds  tolerance for exp/iat checks between machines
 */
@ConfigurationProperties(prefix = "nexus.security.jwt")
public record JwtProperties(
        String secret, long expirationMinutes, String issuer, String audience, long clockSkewSeconds) {

    public static final String DEFAULT_ISSUER = "nexus-api";
    public static final String DEFAULT_AUDIENCE = "nexus-api";
    public static final long DEFAULT_CLOCK_SKEW_SECONDS = 30;

    // Explicit: with a second (convenience) constructor Spring cannot guess
    // which one to bind configuration through.
    @ConstructorBinding
    public JwtProperties {
        if (expirationMinutes <= 0) {
            expirationMinutes = 60;
        }
        if (issuer == null || issuer.isBlank()) {
            issuer = DEFAULT_ISSUER;
        }
        if (audience == null || audience.isBlank()) {
            audience = DEFAULT_AUDIENCE;
        }
        if (clockSkewSeconds <= 0) {
            clockSkewSeconds = DEFAULT_CLOCK_SKEW_SECONDS;
        }
    }

    /** Convenience for tests: defaults for everything but the secret and lifetime. */
    public JwtProperties(String secret, long expirationMinutes) {
        this(secret, expirationMinutes, null, null, 0);
    }
}
