package com.nexus.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** ROADMAP 3.1 / ADR-020: refresh-token rotation, revocation and reuse detection. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RefreshTokenIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "s3cret1234";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void loginReturnsAShortAccessTokenAndARefreshTokenStoredOnlyAsAHash() throws Exception {
        String email = register();
        JsonNode session = login(email);

        assertThat(session.get("expiresInSeconds").asLong()).isBetween(14 * 60L, 15 * 60L);
        assertThat(session.get("refreshExpiresInSeconds").asLong()).isBetween(13 * 86400L, 14 * 86400L);
        String refresh = session.get("refreshToken").asString();
        assertThat(jdbc.queryForList("SELECT token_hash FROM refresh_tokens t JOIN users u ON u.id = t.user_id "
                + "WHERE u.email = ?", String.class, email)).containsExactly(sha256(refresh));
    }

    @Test
    void refreshRotatesAndTheNewPairWorks() throws Exception {
        JsonNode first = login(register());
        JsonNode second = json(refresh(first.get("refreshToken").asString()), 200);

        assertThat(second.get("refreshToken").asString()).isNotEqualTo(first.get("refreshToken").asString());
        assertThat(call("GET", "/me", null, "Bearer " + second.get("accessToken").asString()).statusCode())
                .isEqualTo(200);
        assertThat(refresh(second.get("refreshToken").asString()).statusCode()).isEqualTo(200);   // chain goes on
    }

    @Test
    void reusingARotatedTokenRevokesTheWholeFamily() throws Exception {
        String email = register();
        JsonNode stolen = login(email);                                         // attacker copies this one
        JsonNode legit = json(refresh(stolen.get("refreshToken").asString()), 200);
        JsonNode otherDevice = login(email);                                    // a different session
        pastTheReuseGrace(stolen.get("refreshToken").asString());

        HttpResponse<String> replay = refresh(stolen.get("refreshToken").asString());
        assertThat(replay.statusCode()).isEqualTo(401);
        assertThat(json(replay, 401).get("error").asString()).isEqualTo("invalid_refresh_token");
        // The legitimate client's current token dies too: we cannot tell who is who.
        assertThat(refresh(legit.get("refreshToken").asString()).statusCode()).isEqualTo(401);
        // Only THAT family: the other login is untouched.
        assertThat(refresh(otherDevice.get("refreshToken").asString()).statusCode()).isEqualTo(200);
    }

    @Test
    void reuseOfExpiredRotatedTokenRevokesLiveSuccessor() throws Exception {
        String original = login(register()).get("refreshToken").asString();
        String successor = json(refresh(original), 200).get("refreshToken").asString();
        jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 second' WHERE token_hash = ?",
                sha256(original));

        assertThat(refresh(original).statusCode()).isEqualTo(401);
        assertThat(refresh(successor).statusCode()).isEqualTo(401);
    }

    @Test
    void concurrentLogoutAndRotationLeaveNoLiveRefreshTokenInTheFamily() throws Exception {
        String first = login(register()).get("refreshToken").asString();
        String current = json(refresh(first), 200).get("refreshToken").asString();
        CyclicBarrier startLine = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var rotation = pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return refresh(current);
            });
            var logout = pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return call("POST", "/auth/logout", Map.of("refreshToken", first), null);
            });
            assertThat(logout.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
            assertThat(rotation.get(30, TimeUnit.SECONDS).statusCode()).isIn(200, 401);
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM refresh_tokens
                WHERE family_id = (SELECT family_id FROM refresh_tokens WHERE token_hash = ?)
                  AND revoked_at IS NULL
                """, Integer.class, sha256(first))).isZero();
    }

    @RepeatedTest(3)
    void concurrentRefreshesOfOneSessionAllSucceedInOneFamily() throws Exception {
        // Several web BFF replicas refreshing the same browser session (ADR-057): the losers present
        // the token the winner just rotated - within the grace window that is NOT reuse (ADR-020).
        String email = register();
        String token = login(email).get("refreshToken").asString();
        int clients = 6;
        CyclicBarrier startLine = new CyclicBarrier(clients);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        List<HttpResponse<String>> answers = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return refresh(token);
                }));
            }
            for (Future<HttpResponse<String>> f : futures) {
                answers.add(f.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(answers).extracting(HttpResponse::statusCode).containsOnly(200);
        List<String> successors = answers.stream().map(r -> json(r, 200).get("refreshToken").asString()).toList();
        assertThat(successors).doesNotHaveDuplicates();
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT family_id) FROM refresh_tokens t JOIN users u "
                + "ON u.id = t.user_id WHERE u.email = ?", Integer.class, email)).isEqualTo(1);
        for (String next : successors) {                                       // each one is a normal token
            assertThat(refresh(next).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void aGraceSuccessorWorksAndTheFirstSuccessorStaysValid() throws Exception {
        String original = login(register()).get("refreshToken").asString();
        String first = json(refresh(original), 200).get("refreshToken").asString();
        String second = json(refresh(original), 200).get("refreshToken").asString();    // within the grace

        assertThat(second).isNotEqualTo(first);
        assertThat(refresh(first).statusCode()).isEqualTo(200);
        assertThat(refresh(second).statusCode()).isEqualTo(200);
    }

    @Test
    void theGraceIsBoundedAndThenItIsReuse() throws Exception {
        String original = login(register()).get("refreshToken").asString();
        List<String> successors = new ArrayList<>();
        for (int i = 0; i < 8; i++) {                                           // RefreshToken.MAX_SUCCESSORS
            successors.add(json(refresh(original), 200).get("refreshToken").asString());
        }
        assertThat(refresh(original).statusCode()).as("a 9th successor is a mint, not a retry").isEqualTo(401);
        for (String next : successors) {
            assertThat(refresh(next).statusCode()).as("and it revoked the whole family").isEqualTo(401);
        }
    }

    @Test
    void aRotationInTheFutureGetsNoGrace() throws Exception {
        // Clock skew between API instances: a rotation stamped ahead of this clock is not "recent".
        String original = login(register()).get("refreshToken").asString();
        String current = json(refresh(original), 200).get("refreshToken").asString();
        jdbc.update("UPDATE refresh_tokens SET rotated_at = now() + interval '1 minute' WHERE token_hash = ?",
                sha256(original));

        assertThat(refresh(original).statusCode()).isEqualTo(401);
        assertThat(refresh(current).statusCode()).isEqualTo(401);
    }

    @Test
    void theGraceNeverRevivesALoggedOutFamily() throws Exception {
        String original = login(register()).get("refreshToken").asString();
        String current = json(refresh(original), 200).get("refreshToken").asString();
        assertThat(call("POST", "/auth/logout", Map.of("refreshToken", current), null).statusCode()).isEqualTo(204);

        assertThat(refresh(original).statusCode()).isEqualTo(401);             // rotated 0 s ago, but revoked
    }

    @Test
    void aGraceSuccessorIsStillPartOfTheFamilyForReuseDetection() throws Exception {
        String original = login(register()).get("refreshToken").asString();
        String first = json(refresh(original), 200).get("refreshToken").asString();
        String second = json(refresh(original), 200).get("refreshToken").asString();
        String third = json(refresh(second), 200).get("refreshToken").asString();
        pastTheReuseGrace(second);

        assertThat(refresh(second).statusCode()).isEqualTo(401);                // reuse of the grace branch
        assertThat(refresh(first).statusCode()).as("the other branch dies too").isEqualTo(401);
        assertThat(refresh(third).statusCode()).isEqualTo(401);
    }

    @Test
    void logoutEndsTheSessionAndIsAlwaysA204() throws Exception {
        String email = register();
        JsonNode session = json(refresh(login(email).get("refreshToken").asString()), 200);
        String current = session.get("refreshToken").asString();

        assertThat(call("POST", "/auth/logout", Map.of("refreshToken", current), null).statusCode()).isEqualTo(204);
        assertThat(refresh(current).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/auth/logout", Map.of("refreshToken", current), null).statusCode()).isEqualTo(204);
        assertThat(call("POST", "/auth/logout", Map.of("refreshToken", "x".repeat(43)), null).statusCode())
                .isEqualTo(204);
        assertThat(call("POST", "/auth/logout", Map.of("refreshToken", "garbage"), null).statusCode()).isEqualTo(204);
    }

    @Test
    void everyRefreshFailureIsTheSame401() throws Exception {
        String email = register();
        JsonNode session = login(email);
        String expired = login(email).get("refreshToken").asString();
        jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 second', "
                + "family_expires_at = now() - interval '1 second' WHERE token_hash = ?", sha256(expired));

        String baseline = withoutTimestamp(refresh("x".repeat(43)));
        for (String bad : List.of(expired, "not a token", "")) {
            HttpResponse<String> r = refresh(bad);
            if (bad.isEmpty()) {
                assertThat(r.statusCode()).isEqualTo(400);                      // bean validation, not a token check
                continue;
            }
            assertThat(r.statusCode()).isEqualTo(401);
            assertThat(withoutTimestamp(r)).isEqualTo(baseline);
        }
        assertThat(refresh(session.get("refreshToken").asString()).statusCode()).isEqualTo(200);
    }

    @Test
    void rotationNeverExtendsTheFamilyPastItsAbsoluteCap() throws Exception {
        String email = register();
        String token = login(email).get("refreshToken").asString();
        jdbc.update("UPDATE refresh_tokens SET family_expires_at = now() + interval '1 hour', "
                + "expires_at = now() + interval '1 hour' WHERE token_hash = ?", sha256(token));

        JsonNode next = json(refresh(token), 200);
        assertThat(next.get("refreshExpiresInSeconds").asLong()).isLessThanOrEqualTo(3600);
    }

    @Test
    void changingThePasswordLogsOutEverySession() throws Exception {
        String email = register();
        JsonNode phone = login(email);
        JsonNode laptop = login(email);

        assertThat(call("POST", "/me/password", Map.of("currentPassword", PASSWORD, "newPassword", "brand-new-pass"),
                "Bearer " + laptop.get("accessToken").asString()).statusCode()).isEqualTo(204);

        assertThat(refresh(phone.get("refreshToken").asString()).statusCode()).isEqualTo(401);
        assertThat(refresh(laptop.get("refreshToken").asString()).statusCode()).isEqualTo(401);
    }

    @Test
    void resettingThePasswordLogsOutEverySession() throws Exception {
        String email = register();
        JsonNode session = login(email);
        call("POST", "/auth/password/forgot", Map.of("email", email), null);
        String resetToken = mailpit().await(email, "Reset your password").token();

        assertThat(call("POST", "/auth/password/reset", Map.of("token", resetToken, "newPassword", "brand-new-pass"),
                null).statusCode()).isEqualTo(204);
        assertThat(refresh(session.get("refreshToken").asString()).statusCode()).isEqualTo(401);
    }

    @Test
    void deactivationLogsOutEverySession() throws Exception {
        String email = register();
        JsonNode session = login(email);
        assertThat(call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD),
                "Bearer " + session.get("accessToken").asString()).statusCode()).isEqualTo(204);
        // Revoked by the deactivation itself (checked BEFORE any refresh, which would also revoke),
        // so if an admin ever reactivates the account, old sessions stay dead.
        assertThat(liveRefreshTokens(email)).isZero();
        assertThat(refresh(session.get("refreshToken").asString()).statusCode()).isEqualTo(401);
    }

    @Test
    void aUserDeactivatedBehindTheServicesBackCannotRefresh() throws Exception {
        String email = register();
        String token = login(email).get("refreshToken").asString();
        jdbc.update("UPDATE users SET is_active = false WHERE email = ?", email);   // e.g. by an admin tool

        assertThat(refresh(token).statusCode()).isEqualTo(401);
        assertThat(liveRefreshTokens(email)).as("the family was revoked, not just refused").isZero();
    }

    // --- helpers

    /** Moves the token's rotation back past RefreshToken.REUSE_GRACE (10 s). */
    private void pastTheReuseGrace(String token) throws Exception {
        assertThat(jdbc.update("UPDATE refresh_tokens SET rotated_at = rotated_at - interval '11 seconds' "
                + "WHERE token_hash = ? AND rotated_at IS NOT NULL",
                sha256(token))).isEqualTo(1);
    }

    private int liveRefreshTokens(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_tokens t JOIN users u ON u.id = t.user_id "
                + "WHERE u.email = ? AND t.revoked_at IS NULL", Integer.class, email);
    }

    private String register() throws Exception {
        String email = "rt-" + UUID.randomUUID() + "@example.com";
        assertThat(call("POST", "/auth/register", Map.of("email", email, "password", PASSWORD, "displayName", "R"), null)
                .statusCode()).isEqualTo(201);
        return email;
    }

    private JsonNode login(String email) throws Exception {
        return json(call("POST", "/auth/login", Map.of("email", email, "password", PASSWORD), null), 200);
    }

    private HttpResponse<String> refresh(String token) throws Exception {
        return call("POST", "/auth/refresh", Map.of("refreshToken", token), null);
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

    private String withoutTimestamp(HttpResponse<String> r) {
        ObjectNode node = (ObjectNode) objectMapper.readTree(r.body());
        node.remove("timestamp");
        return node.toString();
    }

    private static String sha256(String raw) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.US_ASCII)));
    }
}
