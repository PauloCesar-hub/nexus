package com.nexus.api.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Jwks;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class JwksKeyLocatorTest {

    @Test
    void knownKeysAreRefreshedAndStaleKeysHaveABoundedLifetime() throws Exception {
        var pair = Jwts.SIG.RS256.keyPair().build();
        var key = Jwks.builder().key(pair.getPublic()).id("current").build();
        String initial = "{\"keys\":[" + Jwks.json(key) + "]}";
        var published = new AtomicReference<>(initial);
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/jwks", exchange -> {
            try (exchange) {
                String body = published.get();
                if (body == null) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        provider.start();
        try {
            var clock = mock(Clock.class);
            Instant initialTime = Instant.parse("2026-01-01T00:00:00Z");
            when(clock.instant()).thenReturn(initialTime);
            var uri = URI.create("http://127.0.0.1:" + provider.getAddress().getPort() + "/jwks");
            var locator = new JwksKeyLocator(uri, Duration.ofSeconds(30), clock);
            JwsHeader header = mock(JwsHeader.class);
            when(header.getAlgorithm()).thenReturn("RS256");
            when(header.getKeyId()).thenReturn("current");
            assertThat(locator.locate(header)).isEqualTo(pair.getPublic());

            published.set(null);
            when(clock.instant()).thenReturn(initialTime.plus(Duration.ofMinutes(5)));
            assertThat(locator.locate(header)).isEqualTo(pair.getPublic());

            when(clock.instant()).thenReturn(initialTime.plus(Duration.ofMinutes(15)));
            assertThatThrownBy(() -> locator.locate(header)).isInstanceOf(UnsupportedJwtException.class)
                    .hasMessage("signing key cache expired");

            var replacement = Jwts.SIG.RS256.keyPair().build();
            var replacementKey = Jwks.builder().key(replacement.getPublic()).id("replacement").build();
            published.set("{\"keys\":[" + Jwks.json(replacementKey) + "]}");
            when(clock.instant()).thenReturn(initialTime.plus(Duration.ofMinutes(16)));
            assertThatThrownBy(() -> locator.locate(header)).isInstanceOf(UnsupportedJwtException.class)
                    .hasMessage("unknown signing key");
        } finally {
            provider.stop(0);
        }
    }
}
