package com.nexus.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Jwks;
import io.jsonwebtoken.security.Keys;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 3.2 / ADR-021: the API as an OIDC Resource Server. A fake provider -
 * an in-process JWKS endpoint with keys generated here - stands in for Keycloak.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OidcResourceServerIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String ISSUER = "https://idp.test/realms/nexus";
    private static final String AUDIENCE = "nexus-api";
    private static final long COOLDOWN_SECONDS = 2;

    private static final KeyPair KEY_1 = Jwts.SIG.RS256.keyPair().build();
    private static final KeyPair KEY_2 = Jwts.SIG.RS256.keyPair().build();
    private static final KeyPair ATTACKER = Jwts.SIG.RS256.keyPair().build();
    private static final AtomicReference<String> PUBLISHED = new AtomicReference<>(jwks(Map.of("k1", KEY_1)));
    private static final AtomicInteger JWKS_FETCHES = new AtomicInteger();
    private static final HttpServer IDP = startIdp();

    @DynamicPropertySource
    static void oidc(DynamicPropertyRegistry registry) {
        registry.add("nexus.security.oidc.issuer", () -> ISSUER);
        registry.add("nexus.security.oidc.audience", () -> AUDIENCE);
        registry.add("nexus.security.oidc.jwks-uri", () -> "http://localhost:" + IDP.getAddress().getPort() + "/jwks");
        registry.add("nexus.security.oidc.jwks-refresh-cooldown-seconds", () -> COOLDOWN_SECONDS);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void firstSignInProvisionsAVerifiedUserAndLaterRequestsReuseIt() throws Exception {
        String subject = UUID.randomUUID().toString();
        String email = "Ext-" + subject + "@Example.com";

        JsonNode me = json(me(token(subject, email, true)), 200);
        assertThat(me.get("email").asString()).isEqualTo(email.toLowerCase(java.util.Locale.ROOT));
        assertThat(me.get("emailVerified").asBoolean()).isTrue();
        assertThat(me.get("displayName").asString()).isEqualTo("Ext User");

        assertThat(json(me(token(subject, email, true)), 200).get("userId").asString())
                .isEqualTo(me.get("userId").asString());
        assertThat(links(subject)).isEqualTo(1);
        assertThat(usersWithEmail(email)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE type = 'EXTERNAL_ACCOUNT_PROVISIONED' "
                + "AND resource_id = ?::uuid AND tenant_id IS NULL", Integer.class, me.get("userId").asString()))
                .as("provisioning is audited once, not on every request (ADR-024)").isEqualTo(1);
    }

    @Test
    void untrustedTokensAreRejectedAndProvisionNothing() throws Exception {
        String subject = UUID.randomUUID().toString();
        String email = "bad-" + subject + "@example.com";
        Instant now = Instant.now();
        byte[] publicKeyAsHmacSecret = KEY_1.getPublic().getEncoded();

        List<String> forged = List.of(
                build(subject, email, true, "https://evil.test", AUDIENCE, "k1", KEY_1.getPrivate(), now),  // issuer
                build(subject, email, true, ISSUER, "other-api", "k1", KEY_1.getPrivate(), now),            // audience
                build(subject, email, true, ISSUER, AUDIENCE, "k1", KEY_1.getPrivate(),
                        now.minusSeconds(3600)),                                                           // expired
                build(subject, email, true, ISSUER, AUDIENCE, "k1", ATTACKER.getPrivate(), now),            // signature
                build(subject, email, true, ISSUER, AUDIENCE, null, KEY_1.getPrivate(), now),               // no kid
                // Alg confusion: HS256 "signed" with the provider's PUBLIC key as the HMAC secret.
                Jwts.builder().issuer(ISSUER).audience().add(AUDIENCE).and().subject(subject)
                        .expiration(Date.from(now.plusSeconds(300))).issuedAt(Date.from(now))
                        .signWith(Keys.hmacShaKeyFor(publicKeyAsHmacSecret), Jwts.SIG.HS256).compact(),
                // alg=none
                Jwts.builder().issuer(ISSUER).audience().add(AUDIENCE).and().subject(subject)
                        .expiration(Date.from(now.plusSeconds(300))).compact());

        for (String token : forged) {
            HttpResponse<String> r = me(token);
            assertThat(r.statusCode()).as(token).isEqualTo(401);
            assertThat(json(r, 401).get("error").asString()).isEqualTo("invalid_token");
        }
        assertThat(links(subject)).isZero();
        assertThat(usersWithEmail(email)).isZero();
    }

    @Test
    void anUnverifiedEmailIsRefused() throws Exception {
        String subject = UUID.randomUUID().toString();
        String email = "unverified-" + subject + "@example.com";
        assertThat(me(token(subject, email, false)).statusCode()).isEqualTo(401);
        assertThat(usersWithEmail(email)).isZero();
    }

    @Test
    void anExistingLocalAccountIsNeverTakenOverByEmail() throws Exception {
        String email = "local-" + UUID.randomUUID() + "@example.com";
        assertThat(call("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234",
                "displayName", "Local"), null).statusCode()).isEqualTo(201);
        String attackerSubject = UUID.randomUUID().toString();

        assertThat(me(token(attackerSubject, email, true)).statusCode()).isEqualTo(401);
        assertThat(links(attackerSubject)).isZero();
        assertThat(call("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null).statusCode())
                .isEqualTo(200);
    }

    @Test
    void aDeactivatedLinkedUserIsRejectedAndNotReprovisioned() throws Exception {
        String subject = UUID.randomUUID().toString();
        String email = "gone-" + subject + "@example.com";
        assertThat(me(token(subject, email, true)).statusCode()).isEqualTo(200);
        assertThat(call("GET", "/organizations", null, "Bearer " + token(subject, email, true)).statusCode())
                .isEqualTo(200);
        jdbc.update("UPDATE users SET is_active = false WHERE email = ?", email);

        // GET /organizations needs only the principal's id - unlike /me it does not reload
        // the user, so this checks the sign-in mapping itself refuses deactivated users.
        assertThat(call("GET", "/organizations", null, "Bearer " + token(subject, email, true)).statusCode())
                .isEqualTo(401);
        assertThat(usersWithEmail(email)).isEqualTo(1);
        assertThat(links(subject)).isEqualTo(1);
    }

    @Test
    void keyRotationAtTheProviderIsPickedUp() throws Exception {
        PUBLISHED.set(jwks(Map.of("k1", KEY_1, "k2", KEY_2)));
        Thread.sleep(COOLDOWN_SECONDS * 1000 + 200);
        String subject = UUID.randomUUID().toString();
        String rotated = build(subject, "rot-" + subject + "@example.com", true, ISSUER, AUDIENCE, "k2",
                KEY_2.getPrivate(), Instant.now());
        assertThat(me(rotated).statusCode()).isEqualTo(200);
    }

    @Test
    void unknownKeyIdsCannotMakeUsHammerTheProvider() throws Exception {
        Thread.sleep(COOLDOWN_SECONDS * 1000 + 200);                        // cooldown window open
        int before = JWKS_FETCHES.get();
        for (int i = 0; i < 5; i++) {
            String bogusKid = build(UUID.randomUUID().toString(), "x@example.com", true, ISSUER, AUDIENCE,
                    "random-" + i, ATTACKER.getPrivate(), Instant.now());
            assertThat(me(bogusKid).statusCode()).isEqualTo(401);
        }
        assertThat(JWKS_FETCHES.get() - before).isEqualTo(1);
    }

    @RepeatedTest(3)
    void concurrentFirstSignInsCreateExactlyOneUser() throws Exception {
        String subject = UUID.randomUUID().toString();
        String email = "race-" + subject + "@example.com";
        String token = token(subject, email, true);
        int clients = 8;
        CyclicBarrier startLine = new CyclicBarrier(clients);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return me(token);
                }));
            }
            for (Future<HttpResponse<String>> f : futures) {
                statuses.add(f.get(30, TimeUnit.SECONDS).statusCode());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).containsOnly(200);
        assertThat(usersWithEmail(email)).isEqualTo(1);
        assertThat(links(subject)).isEqualTo(1);
    }

    @Test
    void nexusOwnTokensKeepWorkingNextToTheProvider() throws Exception {
        String email = "own-" + UUID.randomUUID() + "@example.com";
        call("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "Own"), null);
        String access = json(call("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null), 200)
                .get("accessToken").asString();
        assertThat(me(access).statusCode()).isEqualTo(200);
    }

    // --- fake provider

    private static HttpServer startIdp() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/jwks", exchange -> {
                JWKS_FETCHES.incrementAndGet();
                byte[] body = PUBLISHED.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String jwks(Map<String, KeyPair> keys) {
        List<String> entries = new ArrayList<>();
        keys.forEach((kid, pair) -> entries.add(Jwks.json(Jwks.builder()
                .key((java.security.interfaces.RSAPublicKey) pair.getPublic()).id(kid).build())));
        return "{\"keys\":[" + String.join(",", entries) + "]}";
    }

    private static String token(String subject, String email, boolean emailVerified) {
        return build(subject, email, emailVerified, ISSUER, AUDIENCE, "k1", KEY_1.getPrivate(), Instant.now());
    }

    private static String build(String subject, String email, boolean emailVerified, String issuer, String audience,
                                String kid, PrivateKey key, Instant issuedAt) {
        var builder = Jwts.builder();
        if (kid != null) {
            builder.header().keyId(kid).and();
        }
        return builder.issuer(issuer).audience().add(audience).and().subject(subject)
                .claim("email", email).claim("email_verified", emailVerified).claim("name", "Ext User")
                .issuedAt(Date.from(issuedAt)).expiration(Date.from(issuedAt.plusSeconds(300)))
                .signWith(key, Jwts.SIG.RS256).compact();
    }

    // --- helpers

    private HttpResponse<String> me(String token) throws Exception {
        return call("GET", "/me", null, "Bearer " + token);
    }

    private int links(String subject) {
        return jdbc.queryForObject("SELECT count(*) FROM external_identities WHERE subject = ?", Integer.class, subject);
    }

    private int usersWithEmail(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class,
                email.toLowerCase(java.util.Locale.ROOT));
    }

    private HttpResponse<String> call(String method, String path, Object body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> r, int expectedStatus) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(expectedStatus);
        return objectMapper.readTree(r.body());
    }
}
