package com.nexus.api.identity.infrastructure.security;

import java.util.Arrays;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start with the committed development JWT secret anywhere but a
 * developer machine or a test run (ROADMAP 1.9, ADR-009). Anyone who knows
 * the secret - and it is in the git history - can mint tokens for any user.
 *
 * <p>"Development secret" = any value starting with {@value #DEV_SECRET_PREFIX}
 * (the default in {@code application.yml}), so no literal is duplicated here.
 *
 * <p>Allowed only with explicit dev or test profiles. Other environments
 * supply their own secret, including deployments with no active profile.
 */
@Component
public class JwtSecretGuard {

    static final String DEV_SECRET_PREFIX = "dev-only-";

    private static final Set<String> PROFILES_ALLOWING_DEV_SECRET = Set.of("dev", "test");

    public JwtSecretGuard(JwtProperties properties, Environment environment) {
        check(properties.secret(), environment.getActiveProfiles());
    }

    static void check(String secret, String[] activeProfiles) {
        if (secret == null || !secret.startsWith(DEV_SECRET_PREFIX)) {
            return;
        }
        boolean devOnly = activeProfiles.length > 0
                && Arrays.stream(activeProfiles).allMatch(PROFILES_ALLOWING_DEV_SECRET::contains);
        if (!devOnly) {
            throw new IllegalStateException("Refusing to start: the development JWT secret is in use with profiles "
                    + Arrays.toString(activeProfiles) + ". Set NEXUS_JWT_SECRET (>= 32 random bytes).");
        }
    }
}
