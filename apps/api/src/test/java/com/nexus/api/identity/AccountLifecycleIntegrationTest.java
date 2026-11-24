package com.nexus.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.identity.infrastructure.persistence.UserTokenJpaRepository;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.Mailpit;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** ROADMAP 2.8 / ADR-019: e-mail verification, password reset/change, deactivation - against real SMTP (Mailpit). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountLifecycleIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "s3cret1234";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private final Mailpit mail = mailpit();

    // --- e-mail verification

    @Test
    void registrationSendsAVerificationLinkThatWorksExactlyOnce() throws Exception {
        String email = register();
        String bearer = login(email, PASSWORD);
        assertThat(json(call("GET", "/me", null, bearer)).get("emailVerified").asBoolean()).isFalse();

        String token = mail.await(email, "Confirm your e-mail").token();
        assertThat(call("POST", "/auth/verify-email", Map.of("token", token), null).statusCode()).isEqualTo(204);
        assertThat(json(call("GET", "/me", null, bearer)).get("emailVerified").asBoolean()).isTrue();

        HttpResponse<String> reused = call("POST", "/auth/verify-email", Map.of("token", token), null);
        assertThat(reused.statusCode()).isEqualTo(400);
        assertThat(json(reused).get("error").asString()).isEqualTo("invalid_token");
        assertThat(call("POST", "/me/verify-email/resend", null, bearer).statusCode()).isEqualTo(409);
    }

    @Test
    void onlyTheHashOfATokenIsStored() throws Exception {
        String email = register();
        String token = mail.await(email, "Confirm your e-mail").token();
        List<String> stored = jdbc.queryForList("SELECT t.token_hash FROM user_tokens t JOIN users u ON u.id = t.user_id "
                + "WHERE u.email = ?", String.class, email);
        assertThat(stored).containsExactly(sha256(token));
        assertThat(stored.get(0)).doesNotContain(token);
    }

    @Test
    void everyBadTokenGetsTheSameAnswer() throws Exception {
        String email = register();
        String verification = mail.await(email, "Confirm your e-mail").token();
        jdbc.update("UPDATE user_tokens SET expires_at = now() - interval '1 second' "
                + "WHERE user_id = (SELECT id FROM users WHERE email = ?)", email);

        String baseline = withoutTimestamp(call("POST", "/auth/verify-email", Map.of("token", "x".repeat(43)), null));
        for (HttpResponse<String> bad : List.of(
                call("POST", "/auth/verify-email", Map.of("token", verification), null),           // expired
                call("POST", "/auth/verify-email", Map.of("token", "not a token"), null),          // malformed
                call("POST", "/auth/password/reset",                                              // wrong purpose
                        Map.of("token", verification, "newPassword", "brand-new-pass"), null))) {
            assertThat(bad.statusCode()).isEqualTo(400);
            assertThat(withoutTimestamp(bad)).isEqualTo(baseline);
        }
    }

    @Test
    void resendSupersedesThePreviousLink() throws Exception {
        String email = register();
        String first = mail.await(email, "Confirm your e-mail").token();
        backdateTokens(email);   // past the 60 s mail cooldown (ADR-023)
        assertThat(call("POST", "/me/verify-email/resend", null, login(email, PASSWORD)).statusCode()).isEqualTo(202);
        String second = awaitNewToken(email, "Confirm your e-mail", first);

        assertThat(call("POST", "/auth/verify-email", Map.of("token", first), null).statusCode()).isEqualTo(400);
        assertThat(call("POST", "/auth/verify-email", Map.of("token", second), null).statusCode()).isEqualTo(204);
    }

    // --- password reset

    @Test
    void forgotPasswordAnswersTheSameForUnknownAddressesAndSendsNothing() throws Exception {
        String unknown = "ghost-" + UUID.randomUUID() + "@example.com";
        String known = register();

        HttpResponse<String> forUnknown = call("POST", "/auth/password/forgot", Map.of("email", unknown), null);
        HttpResponse<String> forKnown = call("POST", "/auth/password/forgot", Map.of("email", known), null);
        HttpResponse<String> forMalformed = call("POST", "/auth/password/forgot", Map.of("email", "nope"), null);
        for (HttpResponse<String> r : List.of(forUnknown, forKnown, forMalformed)) {
            assertThat(r.statusCode()).isEqualTo(202);
            assertThat(r.body()).isEmpty();
        }
        mail.await(known, "Reset your password");
        Mailpit.settle();
        assertThat(mail.count(unknown)).isZero();
    }

    @Test
    void resetChangesThePasswordOnceAndVerifiesTheAddress() throws Exception {
        String email = register();
        assertThat(call("POST", "/auth/password/forgot", Map.of("email", email), null).statusCode()).isEqualTo(202);
        String token = mail.await(email, "Reset your password").token();

        // A policy error must not burn the only link.
        HttpResponse<String> weak = call("POST", "/auth/password/reset", Map.of("token", token, "newPassword", "short"), null);
        assertThat(weak.statusCode()).isEqualTo(400);
        assertThat(json(weak).get("error").asString()).isEqualTo("invalid_password");

        assertThat(call("POST", "/auth/password/reset", Map.of("token", token, "newPassword", "brand-new-pass"), null)
                .statusCode()).isEqualTo(204);
        assertThat(call("POST", "/auth/password/reset", Map.of("token", token, "newPassword", "another-pass-1"), null)
                .statusCode()).isEqualTo(400);

        assertThat(call("POST", "/auth/login", Map.of("email", email, "password", PASSWORD), null).statusCode())
                .isEqualTo(401);
        String bearer = login(email, "brand-new-pass");
        assertThat(json(call("GET", "/me", null, bearer)).get("emailVerified").asBoolean()).isTrue();
        mail.await(email, "Your password was changed");
    }

    @Test
    void aResetTokenIsSingleUseUnderConcurrency() throws Exception {
        String email = register();
        call("POST", "/auth/password/forgot", Map.of("email", email), null);
        String token = mail.await(email, "Reset your password").token();

        int clients = 8;
        CyclicBarrier startLine = new CyclicBarrier(clients);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                String newPassword = "concurrent-pass-" + i;
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return call("POST", "/auth/password/reset", Map.of("token", token, "newPassword", newPassword), null);
                }));
            }
            for (Future<HttpResponse<String>> f : futures) {
                statuses.add(f.get(30, TimeUnit.SECONDS).statusCode());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).containsOnlyOnce(204);
        assertThat(statuses.stream().filter(s -> s == 400)).hasSize(clients - 1);
    }

    // --- password change

    @Test
    void changingThePasswordNeedsTheCurrentOneAndKillsPendingResetLinks() throws Exception {
        String email = register();
        String bearer = login(email, PASSWORD);
        call("POST", "/auth/password/forgot", Map.of("email", email), null);
        String pendingReset = mail.await(email, "Reset your password").token();

        HttpResponse<String> wrong = call("POST", "/me/password",
                Map.of("currentPassword", "not-my-password", "newPassword", "brand-new-pass"), bearer);
        assertThat(wrong.statusCode()).isEqualTo(400);
        assertThat(json(wrong).get("error").asString()).isEqualTo("invalid_current_password");
        login(email, PASSWORD);                                                    // unchanged

        assertThat(call("POST", "/me/password", Map.of("currentPassword", PASSWORD, "newPassword", "brand-new-pass"),
                bearer).statusCode()).isEqualTo(204);
        login(email, "brand-new-pass");
        assertThat(call("POST", "/auth/password/reset", Map.of("token", pendingReset, "newPassword", "attacker-pass"),
                null).statusCode()).isEqualTo(400);
    }

    @Test
    void passwordChangeAndResetCannotBothUseTheOldCredential() throws Exception {
        String email = register();
        String bearer = login(email, PASSWORD);
        assertThat(call("POST", "/auth/password/forgot", Map.of("email", email), null).statusCode()).isEqualTo(202);
        String token = mail.await(email, "Reset your password").token();

        CyclicBarrier startLine = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var change = pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return call("POST", "/me/password",
                        Map.of("currentPassword", PASSWORD, "newPassword", "changed-password"), bearer).statusCode();
            });
            var reset = pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return call("POST", "/auth/password/reset",
                        Map.of("token", token, "newPassword", "reset-password"), null).statusCode();
            });
            assertThat(List.of(change.get(20, TimeUnit.SECONDS), reset.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(204, 400);
        }
    }

    // --- deactivation

    @Test
    void theSoleOwnerOfAnOrganizationCannotDeactivate() throws Exception {
        String email = register();
        String bearer = login(email, PASSWORD);
        String org = json(call("POST", "/organizations",
                Map.of("name", "O", "slug", "o-" + UUID.randomUUID().toString().substring(0, 8)), bearer)).get("id").asString();

        HttpResponse<String> blocked = call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD), bearer);
        assertThat(blocked.statusCode()).isEqualTo(409);
        assertThat(json(blocked).get("error").asString()).isEqualTo("sole_owner");
        assertThat(call("GET", "/me", null, bearer).statusCode()).isEqualTo(200);   // still active

        String coOwner = register();
        assertThat(call("POST", "/organizations/" + org + "/members", Map.of("email", coOwner, "role", "OWNER"), bearer)
                .statusCode()).isEqualTo(201);
        assertThat(call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD), bearer).statusCode())
                .isEqualTo(204);

        String remainingOwner = login(coOwner, PASSWORD);
        HttpResponse<String> last = call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD), remainingOwner);
        assertThat(last.statusCode()).isEqualTo(409);
        assertThat(json(last).get("error").asString()).isEqualTo("sole_owner");
    }

    @Test
    void concurrentDeactivationLeavesOneActiveOwner() throws Exception {
        String first = register();
        String second = register();
        String firstBearer = login(first, PASSWORD);
        String secondBearer = login(second, PASSWORD);
        String org = json(call("POST", "/organizations", Map.of("name", "Owners",
                "slug", "owners-" + UUID.randomUUID()), firstBearer)).get("id").asString();
        assertThat(call("POST", "/organizations/" + org + "/members",
                Map.of("email", second, "role", "OWNER"), firstBearer).statusCode()).isEqualTo(201);

        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> requests = new ArrayList<>();
            for (String bearer : List.of(firstBearer, secondBearer)) {
                requests.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD), bearer).statusCode();
                }));
            }
            assertThat(List.of(requests.get(0).get(20, TimeUnit.SECONDS), requests.get(1).get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(204, 409);
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM organization_members m
                JOIN users u ON u.id = m.user_id
                JOIN roles r ON r.id = m.role_id
                WHERE m.organization_id = ? AND u.is_active AND r.name = 'OWNER'
                """, Integer.class, UUID.fromString(org))).isEqualTo(1);
    }

    @Test
    void aDeactivatedAccountCannotLogInOrReset() throws Exception {
        String email = register();
        String bearer = login(email, PASSWORD);
        assertThat(call("POST", "/me/deactivate", Map.of("currentPassword", "wrong-password"), bearer).statusCode())
                .isEqualTo(400);
        call("POST", "/auth/password/forgot", Map.of("email", email), null);
        String pendingReset = mail.await(email, "Reset your password").token();

        assertThat(call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD), bearer).statusCode())
                .isEqualTo(204);

        HttpResponse<String> loginAttempt = call("POST", "/auth/login", Map.of("email", email, "password", PASSWORD), null);
        assertThat(loginAttempt.statusCode()).isEqualTo(401);
        assertThat(json(loginAttempt).get("error").asString()).isEqualTo("invalid_credentials");
        assertThat(call("GET", "/me", null, bearer).statusCode()).isEqualTo(401);
        assertThat(call("POST", "/auth/password/reset", Map.of("token", pendingReset, "newPassword", "brand-new-pass"),
                null).statusCode()).isEqualTo(400);

        int before = mail.count(email);
        assertThat(call("POST", "/auth/password/forgot", Map.of("email", email), null).statusCode()).isEqualTo(202);
        Mailpit.settle();
        assertThat(mail.count(email)).isEqualTo(before);                           // nothing sent
    }

    @Test
    void aDuplicateRegistrationSendsNoSecondEmail() throws Exception {
        String email = register();
        mail.await(email, "Confirm your e-mail");
        assertThat(call("POST", "/auth/register", Map.of("email", email, "password", PASSWORD, "displayName", "Dup"), null)
                .statusCode()).isEqualTo(409);
        Mailpit.settle();
        assertThat(mail.count(email)).isEqualTo(1);
    }

    @Test
    void repeatedRequestsWithinTheCooldownSendOneMail() throws Exception {
        String email = register();
        mail.await(email, "Confirm your e-mail");
        String bearer = login(email, PASSWORD);
        int clients = 3;
        CyclicBarrier startLine = new CyclicBarrier(clients);
        try (ExecutorService pool = Executors.newFixedThreadPool(clients)) {
            List<Future<Integer>> requests = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                requests.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return call("POST", "/auth/password/forgot", Map.of("email", email), null).statusCode();
                }));
            }
            for (Future<Integer> request : requests) {
                assertThat(request.get(20, TimeUnit.SECONDS)).isEqualTo(202);
                assertThat(call("POST", "/me/verify-email/resend", null, bearer).statusCode()).isEqualTo(202);
            }
        }
        mail.await(email, "Reset your password");
        Mailpit.settle();
        assertThat(mail.count(email)).isEqualTo(2);   // the registration mail + ONE reset mail, no resends
    }

    @Test
    void deactivationRejectsAnExistingTokenOnOrganizationRoutes() throws Exception {
        String owner = login(register(), PASSWORD);
        String memberEmail = register();
        String member = login(memberEmail, PASSWORD);
        String org = json(call("POST", "/organizations", Map.of("name", "Organization",
                "slug", "org-" + UUID.randomUUID()), owner)).get("id").asString();
        assertThat(call("POST", "/organizations/" + org + "/members",
                Map.of("email", memberEmail, "role", "MEMBER"), owner).statusCode()).isEqualTo(201);
        String path = "/organizations/" + org;
        assertThat(call("GET", path, null, member).statusCode()).isEqualTo(200);

        assertThat(call("POST", "/me/deactivate", Map.of("currentPassword", PASSWORD), member).statusCode())
                .isEqualTo(204);
        HttpResponse<String> denied = call("GET", path, null, member);
        assertThat(denied.statusCode()).isEqualTo(401);
        assertThat(json(denied).get("error").asString()).isEqualTo("invalid_token");
    }

    @Test
    void cooldownQueryUsesTheIssuanceIndexWithHistoricalTokens() throws Exception {
        String email = register();
        UUID user = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        String salt = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO user_tokens (id, user_id, purpose, token_hash, created_at, expires_at, used_at)
                SELECT gen_random_uuid(), ?, 'PASSWORD_RESET', md5(? || n) || md5(n || ?),
                       now() - interval '2 days', now() - interval '1 day', now() - interval '1 day'
                FROM generate_series(1, 20000) AS n
                """, user, salt, salt);
        jdbc.execute("ANALYZE user_tokens");
        Map<String, ?> parameters = Map.of("userId", user, "purpose", "PASSWORD_RESET",
                "since", Timestamp.from(Instant.now().minusSeconds(60)));
        List<String> plan = new NamedParameterJdbcTemplate(jdbc).queryForList(
                "EXPLAIN (ANALYZE, BUFFERS) " + UserTokenJpaRepository.ISSUED_SINCE, parameters, String.class);

        assertThat(String.join("\n", plan)).contains("idx_user_tokens_issuance").doesNotContain("Seq Scan");
    }

    // --- helpers

    private void backdateTokens(String email) {
        jdbc.update("UPDATE user_tokens SET created_at = now() - interval '2 minutes' "
                + "WHERE user_id = (SELECT id FROM users WHERE email = ?)", email);
    }

    private String register() throws Exception {
        String email = "acct-" + UUID.randomUUID() + "@example.com";
        HttpResponse<String> r = call("POST", "/auth/register", Map.of("email", email, "password", PASSWORD,
                "displayName", "Ana"), null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return email;
    }

    private String login(String email, String password) throws Exception {
        HttpResponse<String> r = call("POST", "/auth/login", Map.of("email", email, "password", password), null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return "Bearer " + json(r).get("accessToken").asString();
    }

    private String awaitNewToken(String email, String subject, String previous) {
        for (int i = 0; i < 100; i++) {
            String token = mail.await(email, subject).token();
            if (!token.equals(previous)) {
                return token;
            }
            Mailpit.settle();
        }
        throw new AssertionError("no new token");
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

    private JsonNode json(HttpResponse<String> r) {
        return objectMapper.readTree(r.body());
    }

    private String withoutTimestamp(HttpResponse<String> r) {
        ObjectNode node = (ObjectNode) json(r);
        node.remove("timestamp");
        return node.toString();
    }

    private static String sha256(String raw) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.US_ASCII)));
    }
}
