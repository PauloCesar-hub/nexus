package com.nexus.api.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ADR-071. The cleanup must never change an answer: deleting a row too early would hide the theft
 * of a session, or hand out new password guesses.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ExpiredCredentialCleanupIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "s3cret1234";
    private static final int ALL = 1_000;

    @DynamicPropertySource
    static void realThrottle(DynamicPropertyRegistry registry) {
        registry.add("nexus.security.login-throttle.max-attempts", () -> 5);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private PlatformTransactionManager transactions;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private ExpiredCredentialCleanup cleanup;

    /** The database is shared: start from one where nothing can be deleted, so that counts are exact. */
    @BeforeEach
    void nothingLeftToDelete() {
        cleanup = cleanup("worker", true, Duration.ofMinutes(15));
        while (!cleanup.run(ALL, 10).equals(new ExpiredCredentialCleanup.Purged(0, 0))) {
            meters.clear();
        }
        meters.clear();
        cleanup = cleanup("worker", true, Duration.ofMinutes(15));
    }

    // --- refresh tokens

    @Test
    void anExpiredRotatedTokenOfALiveSessionStaysAndStillRevealsTheft() throws Exception {
        String email = register();
        String stolen = login(email);
        String legitimate = refreshed(stolen);
        // Long past its own expiry and the reuse grace; only the session (family) is still alive.
        jdbc.update("UPDATE refresh_tokens SET created_at = now() - interval '29 days', rotated_at = now() - interval '28 days', "
                + "expires_at = now() - interval '15 days', family_expires_at = now() + interval '1 hour' "
                + "WHERE token_hash = ?", sha256(stolen));

        assertThat(cleanup.run(ALL, 10).tokens()).isZero();

        assertThat(refresh(stolen).getStatus()).isEqualTo(401);
        assertThat(refresh(legitimate).getStatus()).as("the theft was detected: the session is over").isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ? AND revoked_at IS NOT NULL",
                Integer.class, sha256(legitimate))).isEqualTo(1);
    }

    @Test
    void revokedTokensOfALiveSessionStay() throws Exception {
        String token = login(register());
        jdbc.update("UPDATE refresh_tokens SET revoked_at = now() - interval '20 days' WHERE token_hash = ?", sha256(token));
        assertThat(cleanup.run(ALL, 10).tokens()).isZero();
        assertThat(exists(token)).isTrue();
    }

    @Test
    void aSessionIsDeletedWholeADayAfterItEndsAndNoOtherIsTouched() throws Exception {
        String email = register();
        String first = login(email);
        String second = refreshed(first);
        String otherDevice = login(email);

        endFamilyOf(first, "23 hours 59 minutes");
        assertThat(cleanup.run(ALL, 10).tokens()).as("inside the margin").isZero();

        endFamilyOf(first, "24 hours 1 minute");
        assertThat(cleanup.run(ALL, 10)).isEqualTo(new ExpiredCredentialCleanup.Purged(2, 0));
        assertThat(exists(first)).isFalse();
        assertThat(exists(second)).isFalse();
        assertThat(refresh(otherDevice).getStatus()).isEqualTo(200);
        assertThat(purged("refresh_token")).isEqualTo(2);
    }

    @Test
    void aTokenOfAnEndedSessionGetsTheSameAnswerBeforeAndAfter() throws Exception {
        String rotated = login(register());
        String current = refreshed(rotated);
        endFamilyOf(rotated, "2 days");
        List<String> before = List.of(answer(rotated), answer(current), logout(current));

        assertThat(cleanup.run(ALL, 10).tokens()).isEqualTo(2);

        assertThat(List.of(answer(rotated), answer(current), logout(current))).isEqualTo(before);
    }

    // --- login throttles

    @Test
    void aBlockedAccountStaysBlocked() throws Exception {
        String email = register();
        for (int i = 0; i < 5; i++) {
            assertThat(attempt(email, "wrong-password")).isEqualTo(401);
        }
        assertThat(attempt(email, PASSWORD)).isEqualTo(429);
        jdbc.update("UPDATE login_throttles SET window_started_at = now() - interval '14 minutes' WHERE email_key = ?", email);

        assertThat(cleanup.run(ALL, 10).throttles()).isZero();

        assertThat(attempt(email, PASSWORD)).as("no new guesses").isEqualTo(429);
    }

    @Test
    void aThrottleIsDeletedADayAfterItsWindowEnds() {
        String inside = throttle("1 day 14 minutes");
        String past = throttle("1 day 16 minutes");
        assertThat(cleanup.run(ALL, 10)).isEqualTo(new ExpiredCredentialCleanup.Purged(0, 1));
        assertThat(throttles(inside)).isEqualTo(1);
        assertThat(throttles(past)).isZero();
        assertThat(purged("login_throttle")).isEqualTo(1);
    }

    @Test
    void aLongerConfiguredWindowKeepsItsThrottlesLonger() {
        ExpiredCredentialCleanup twoDays = cleanup("worker", true, Duration.ofDays(2));
        String stillCounting = throttle("47 hours");
        String past = throttle("73 hours");
        assertThat(twoDays.run(ALL, 10).throttles()).isEqualTo(1);
        assertThat(throttles(stillCounting)).isEqualTo(1);
        assertThat(throttles(past)).isZero();
    }

    // --- how it runs

    /**
     * In another thread: a cleanup that waits for the lock cannot be interrupted, and would hang the
     * whole build. Here it fails after 10 s, and closing the connection releases the row.
     */
    @Test
    void aRowInUseIsSkippedWithoutWaitingAndAChangedRowIsKept() throws Exception {
        String used = throttle("3 days");
        String free = throttle("3 days");
        try (Connection login = dataSource.getConnection()) {
            login.setAutoCommit(false);
            try (var update = login.prepareStatement(
                    "UPDATE login_throttles SET attempts = 1, window_started_at = now() WHERE email_key = ?")) {
                update.setString(1, used);
                assertThat(update.executeUpdate()).isEqualTo(1);
            }
            assertThat(CompletableFuture.supplyAsync(() -> cleanup.run(ALL, 10)).get(10, TimeUnit.SECONDS).throttles())
                    .as("only the free one, and no waiting").isEqualTo(1);
            login.commit();
            login.setAutoCommit(true);
        }
        assertThat(throttles(free)).isZero();
        assertThat(cleanup.run(ALL, 10).throttles()).as("its window is new now").isZero();
        assertThat(throttles(used)).isEqualTo(1);
    }

    @Test
    void oneRunIsBoundedAndTheNextOneContinuesWithTheOldestFirst() throws Exception {
        List<String> keys = List.of(throttle("9 days"), throttle("8 days"), throttle("7 days"), throttle("6 days"),
                throttle("5 days"));
        String email = register();
        for (int i = 0; i < 5; i++) {
            endFamilyOf(login(email), (9 - i) + " days");
        }
        assertThat(cleanup.run(2, 2)).isEqualTo(new ExpiredCredentialCleanup.Purged(4, 4));
        assertThat(throttles(keys.get(4))).as("the newest is left").isEqualTo(1);
        assertThat(cleanup.run(2, 2)).isEqualTo(new ExpiredCredentialCleanup.Purged(1, 1));
    }

    @Test
    void itRunsOnlyOnAnEnabledWorker() {
        String old = throttle("3 days");
        cleanup("api", true, Duration.ofMinutes(15)).scheduled();
        cleanup("worker", false, Duration.ofMinutes(15)).scheduled();
        assertThat(throttles(old)).isEqualTo(1);
        cleanup("api,worker", true, Duration.ofMinutes(15)).scheduled();
        assertThat(throttles(old)).isZero();
    }

    /** Realistic volume in ONE transaction that is rolled back, with nothing disabled in the planner. */
    @Test
    void findingAndDeletingBothUseAnIndex() throws Exception {
        String email = register();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.update("INSERT INTO refresh_tokens (id, user_id, family_id, token_hash, expires_at, family_expires_at) "
                    + "SELECT gen_random_uuid(), u.id, gen_random_uuid(), encode(sha256((u.id::text || g)::bytea), 'hex'), "
                    + "now() - interval '40 days' + g * interval '2 minutes', now() - interval '40 days' + g * interval '2 minutes' "
                    + "FROM users u, generate_series(1, 40000) g WHERE u.email = ?", email);
            jdbc.update("INSERT INTO login_throttles (email_key, attempts, window_started_at) "
                    + "SELECT 'plan-' || g || '@example.com', 1, now() - interval '40 days' + g * interval '1 minute' "
                    + "FROM generate_series(1, 40000) g");
            jdbc.execute("ANALYZE refresh_tokens");
            jdbc.execute("ANALYZE login_throttles");
            assertThat(plan(ExpiredCredentialCleanup.DELETE_TOKENS)).contains("idx_refresh_tokens_family_expiry", "refresh_tokens_pkey")
                    .doesNotContain("Seq Scan", "Sort");
            assertThat(plan(ExpiredCredentialCleanup.DELETE_THROTTLES)).contains("idx_login_throttles_window", "login_throttles_pkey")
                    .doesNotContain("Seq Scan", "Sort");
        });
    }

    // --- helpers

    private ExpiredCredentialCleanup cleanup(String roles, boolean enabled, Duration window) {
        return new ExpiredCredentialCleanup(jdbc, new RuntimeRoles(roles), meters, enabled, window);
    }

    private double purged(String kind) {
        return meters.get("nexus.security.credentials.purged").tag("kind", kind).counter().count();
    }

    private String plan(String sql) {
        return String.join("\n", jdbc.queryForList("EXPLAIN " + sql, String.class,
                Duration.ofDays(1).toSeconds(), ExpiredCredentialCleanup.BATCH_SIZE));
    }

    private String throttle(String age) {
        String key = "cleanup-" + UUID.randomUUID() + "@example.com";
        jdbc.update("INSERT INTO login_throttles (email_key, attempts, window_started_at) "
                + "VALUES (?, 5, now() - ?::interval)", key, age);
        return key;
    }

    private int throttles(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM login_throttles WHERE email_key = ?", Integer.class, key);
    }

    private void endFamilyOf(String token, String ago) throws Exception {
        assertThat(jdbc.update("UPDATE refresh_tokens SET expires_at = now() - ?::interval, "
                + "family_expires_at = now() - ?::interval WHERE family_id = "
                + "(SELECT family_id FROM refresh_tokens WHERE token_hash = ?)", ago, ago, sha256(token))).isPositive();
    }

    private boolean exists(String token) throws Exception {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Integer.class,
                sha256(token)) == 1;
    }

    private String register() throws Exception {
        String email = "cleanup-" + UUID.randomUUID() + "@example.com";
        assertThat(call("/auth/register", Map.of("email", email, "password", PASSWORD, "displayName", "C")).getStatus())
                .isEqualTo(201);
        return email;
    }

    private String login(String email) throws Exception {
        MockHttpServletResponse response = call("/auth/login", Map.of("email", email, "password", PASSWORD));
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString()).get("refreshToken").asString();
    }

    private int attempt(String email, String password) throws Exception {
        return call("/auth/login", Map.of("email", email, "password", password)).getStatus();
    }

    private MockHttpServletResponse refresh(String token) throws Exception {
        return call("/auth/refresh", Map.of("refreshToken", token));
    }

    private String refreshed(String token) throws Exception {
        MockHttpServletResponse response = refresh(token);
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString()).get("refreshToken").asString();
    }

    private String answer(String token) throws Exception {
        MockHttpServletResponse response = refresh(token);
        ObjectNode body = (ObjectNode) json.readTree(response.getContentAsString());
        body.remove("timestamp");
        return response.getStatus() + " " + body;
    }

    private String logout(String token) throws Exception {
        MockHttpServletResponse response = call("/auth/logout", Map.of("refreshToken", token));
        return response.getStatus() + " " + response.getContentAsString();
    }

    private MockHttpServletResponse call(String path, Object body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andReturn().getResponse();
    }

    private static String sha256(String raw) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    }
}
