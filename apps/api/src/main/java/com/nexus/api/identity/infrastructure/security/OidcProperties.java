package com.nexus.api.identity.infrastructure.security;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * External OIDC provider whose access tokens the API accepts (ADR-021).
 * Disabled unless {@code issuer} is set: then only Nexus' own HS256 tokens work.
 *
 * @param issuer                     {@code iss} required on external tokens (e.g. the Keycloak realm URL)
 * @param audience                   {@code aud} required - the provider must issue tokens FOR this API
 * @param jwksUri                    where the provider publishes its public signing keys
 * @param clockSkewSeconds           tolerance for exp/nbf/iat
 * @param jwksRefreshCooldownSeconds at most one JWKS fetch per this many seconds, however many unknown
 *                                   {@code kid}s arrive (otherwise forged tokens could make us hammer the IdP)
 * @param allowHttpJwks              plain-HTTP JWKS outside localhost (docker compose network only)
 */
@ConfigurationProperties(prefix = "nexus.security.oidc")
public record OidcProperties(String issuer, String audience, String jwksUri, long clockSkewSeconds,
                             long jwksRefreshCooldownSeconds, boolean allowHttpJwks) {

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    @ConstructorBinding
    public OidcProperties {
        if (clockSkewSeconds <= 0) {
            clockSkewSeconds = 30;
        }
        if (jwksRefreshCooldownSeconds <= 0) {
            jwksRefreshCooldownSeconds = 30;
        }
        if (issuer != null && !issuer.isBlank()) {
            if (audience == null || audience.isBlank() || jwksUri == null || jwksUri.isBlank()) {
                throw new IllegalStateException(
                        "nexus.security.oidc.issuer is set: audience and jwks-uri are required too (ADR-021)");
            }
            URI uri = URI.create(jwksUri);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            boolean loopback = LOOPBACK.contains(uri.getHost());
            if (!"https".equals(scheme) && !(("http".equals(scheme)) && (loopback || allowHttpJwks))) {
                throw new IllegalStateException("nexus.security.oidc.jwks-uri must be https (ADR-021): the keys "
                        + "fetched there decide which tokens are trusted");
            }
        }
    }

    public boolean enabled() {
        return issuer != null && !issuer.isBlank();
    }
}
