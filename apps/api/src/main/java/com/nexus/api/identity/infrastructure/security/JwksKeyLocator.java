package com.nexus.api.identity.infrastructure.security;

import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Jwk;
import io.jsonwebtoken.security.JwkSet;
import io.jsonwebtoken.security.Jwks;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.Key;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves the provider's public key for a token's {@code kid} (ADR-021).
 * Keys are cached; an unknown {@code kid} (key rotation at the provider)
 * triggers a re-fetch - at most one per cooldown, so forged tokens with random
 * {@code kid}s cannot turn the API into a JWKS-fetching amplifier. A failed
 * fetch keeps the old keys. Only PUBLIC keys are ever used: a symmetric
 * "key" in a JWKS could otherwise make an HMAC token verify (alg confusion).
 */
final class JwksKeyLocator extends LocatorAdapter<Key> {

    private static final Logger log = LoggerFactory.getLogger(JwksKeyLocator.class);
    private static final Set<String> ALGORITHMS = Set.of("RS256", "ES256");
    private static final Duration REFRESH_AGE = Duration.ofMinutes(5);
    private static final Duration MAX_AGE = Duration.ofMinutes(15);

    private record KeySet(Map<String, PublicKey> keys, Instant fetchedAt) {
    }

    private final URI jwksUri;
    private final Duration cooldown;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private final Clock clock;
    private volatile KeySet cache = new KeySet(Map.of(), Instant.MIN);
    private Instant lastFetch = Instant.MIN;

    JwksKeyLocator(URI jwksUri, Duration cooldown, Clock clock) {
        this.jwksUri = jwksUri;
        this.cooldown = cooldown;
        this.clock = clock;
    }

    @Override
    protected Key locate(JwsHeader header) {
        if (!ALGORITHMS.contains(header.getAlgorithm())) {
            throw new UnsupportedJwtException("external tokens must be RS256 or ES256");
        }
        String kid = header.getKeyId();
        if (kid == null || kid.isBlank()) {
            throw new UnsupportedJwtException("external tokens must name their key (kid)");
        }
        KeySet snapshot = cache;
        if (!snapshot.keys().containsKey(kid) || !clock.instant().isBefore(snapshot.fetchedAt().plus(REFRESH_AGE))) {
            refreshIfAllowed(kid);
            snapshot = cache;
        }
        if (!clock.instant().isBefore(snapshot.fetchedAt().plus(MAX_AGE))) {
            throw new UnsupportedJwtException("signing key cache expired");
        }
        PublicKey key = snapshot.keys().get(kid);
        if (key == null) {
            throw new UnsupportedJwtException("unknown signing key");
        }
        return key;
    }

    private synchronized void refreshIfAllowed(String kid) {
        Instant now = clock.instant();
        if (now.isBefore(lastFetch.plus(cooldown))
                || (cache.keys().containsKey(kid) && now.isBefore(cache.fetchedAt().plus(REFRESH_AGE)))) {
            return;
        }
        lastFetch = now;
        try {
            HttpResponse<String> response = http.send(
                    HttpRequest.newBuilder(jwksUri).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("JWKS fetch failed: HTTP {}", response.statusCode());
                return;
            }
            JwkSet set = Jwks.setParser().ignoreUnsupported(true).build().parse(response.body());
            Map<String, PublicKey> fresh = new HashMap<>();
            for (Jwk<?> jwk : set.getKeys()) {
                if (jwk.getId() != null && jwk.toKey() instanceof PublicKey publicKey) {
                    fresh.put(jwk.getId(), publicKey);
                }
            }
            cache = new KeySet(Map.copyOf(fresh), clock.instant());
            log.info("JWKS loaded: {} public keys", fresh.size());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("JWKS fetch interrupted");
        } catch (Exception failure) {   // network or parse: keep serving with the keys we have
            log.warn("JWKS fetch failed: {}", failure.getClass().getSimpleName());
        }
    }
}
