package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 5.3 / ADR-028: Idempotency-Key on mutating requests, over real HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdempotencyKeyIntegrationTest extends AbstractPostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private final HttpClient http = HttpClient.newHttpClient();
    private String owner;
    private UUID project;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("idem-" + UUID.randomUUID() + "@example.com");
        String org = id(send("POST", "/organizations", Map.of("name", "I", "slug", "i-" + suffix()), owner, null));
        project = UUID.fromString(id(send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "IDM"),
                owner, null)));
    }

    @Test
    void theSameKeyAndRequestReplaysTheFirstResponseAndRunsOnce() throws Exception {
        String key = UUID.randomUUID().toString();
        HttpResponse<String> first = send("POST", "/issues", Map.of("projectId", project, "title", "once"), owner, key);
        HttpResponse<String> second = send("POST", "/issues", Map.of("projectId", project, "title", "once"), owner, key);

        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(second.statusCode()).isEqualTo(201);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(second.headers().firstValue("Idempotent-Replayed")).contains("true");
        assertThat(first.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(issues("once")).isEqualTo(1);
    }

    @Test
    void reusingAKeyForADifferentRequestIsRefused() throws Exception {
        String key = UUID.randomUUID().toString();
        send("POST", "/issues", Map.of("projectId", project, "title", "a"), owner, key);
        HttpResponse<String> other = send("POST", "/issues", Map.of("projectId", project, "title", "b"), owner, key);
        assertThat(other.statusCode()).isEqualTo(422);
        assertThat(error(other)).isEqualTo("idempotency_key_reused");
        assertThat(issues("b")).isZero();
    }

    @Test
    void withoutAKeyEveryRequestRuns() throws Exception {
        send("POST", "/issues", Map.of("projectId", project, "title", "twice"), owner, null);
        send("POST", "/issues", Map.of("projectId", project, "title", "twice"), owner, null);
        assertThat(issues("twice")).isEqualTo(2);
    }

    @Test
    void keysArePerUserSoNobodyReplaysSomeoneElsesResponse() throws Exception {
        String key = "shared-key-" + UUID.randomUUID();
        send("POST", "/issues", Map.of("projectId", project, "title", "mine"), owner, key);
        String stranger = login("idem-s-" + UUID.randomUUID() + "@example.com");
        HttpResponse<String> theirs = send("POST", "/organizations", Map.of("name", "S", "slug", "s-" + suffix()),
                stranger, key);
        assertThat(theirs.statusCode()).as("a fresh key for this user, not a 422 or a replay").isEqualTo(201);
        assertThat(theirs.headers().firstValue("Idempotent-Replayed")).isEmpty();
    }

    @Test
    void aServerErrorReleasesTheKeySoTheRetryRunsForReal() throws Exception {
        String key = UUID.randomUUID().toString();
        jdbc.execute("CREATE FUNCTION test_refuse_issue() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "RAISE EXCEPTION 'down'; END; $$");
        jdbc.execute("CREATE TRIGGER test_refuse_issue BEFORE INSERT ON issues FOR EACH ROW "
                + "EXECUTE FUNCTION test_refuse_issue()");
        try {
            assertThat(send("POST", "/issues", Map.of("projectId", project, "title", "retry"), owner, key).statusCode())
                    .isEqualTo(500);
        } finally {
            jdbc.execute("DROP TRIGGER test_refuse_issue ON issues");
            jdbc.execute("DROP FUNCTION test_refuse_issue()");
        }
        HttpResponse<String> retry = send("POST", "/issues", Map.of("projectId", project, "title", "retry"), owner, key);
        assertThat(retry.statusCode()).isEqualTo(201);
        assertThat(retry.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(issues("retry")).isEqualTo(1);
    }

    @Test
    void aFullDiskIs503OnBothPathsAndTheRetryRunsForReal() throws Exception {
        // Chaos F4 (ADR-066): Hibernate raises SQLSTATE 53100 untranslated - it was a 500.
        String key = UUID.randomUUID().toString();
        jdbc.execute("CREATE FUNCTION test_disk_full() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "RAISE EXCEPTION 'could not extend file' USING ERRCODE = 'disk_full'; END; $$");
        jdbc.execute("CREATE TRIGGER test_disk_full BEFORE INSERT ON issues FOR EACH ROW "
                + "EXECUTE FUNCTION test_disk_full()");
        try {
            HttpResponse<String> idempotent = send("POST", "/issues", Map.of("projectId", project, "title", "disk"),
                    owner, key);
            assertThat(idempotent.statusCode()).isEqualTo(503);
            assertThat(idempotent.body()).contains("idempotency_unavailable").doesNotContain("extend");
            HttpResponse<String> plain = send("POST", "/issues", Map.of("projectId", project, "title", "disk"),
                    owner, null);
            assertThat(plain.statusCode()).isEqualTo(503);
            assertThat(plain.body()).contains("database_unavailable").doesNotContain("extend");
        } finally {
            jdbc.execute("DROP TRIGGER test_disk_full ON issues");
            jdbc.execute("DROP FUNCTION test_disk_full()");
        }
        HttpResponse<String> retry = send("POST", "/issues", Map.of("projectId", project, "title", "disk"), owner, key);
        assertThat(retry.statusCode()).isEqualTo(201);
        assertThat(retry.headers().firstValue("Idempotent-Replayed")).isEmpty();
        assertThat(issues("disk")).isEqualTo(1);
    }

    @Test
    void aFailureStoringTheResponseRollsBackTheIssueBeforeRetry() throws Exception {
        String key = UUID.randomUUID().toString();
        var payload = Map.of("projectId", project, "title", "completion-failure");
        jdbc.execute("""
                CREATE FUNCTION test_fail_idempotency_completion() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.state = 'COMPLETED' THEN RAISE EXCEPTION 'test completion failure'; END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("""
                CREATE TRIGGER test_fail_idempotency_completion BEFORE UPDATE ON idempotency_keys
                FOR EACH ROW EXECUTE FUNCTION test_fail_idempotency_completion()
                """);
        try {
            var response = send("POST", "/issues", payload, owner, key);
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(issues("completion-failure")).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = 'IssueCreated' "
                    + "AND payload->>'title' = ?", Integer.class, "completion-failure")).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER test_fail_idempotency_completion ON idempotency_keys");
            jdbc.execute("DROP FUNCTION test_fail_idempotency_completion()");
        }
        assertThat(send("POST", "/issues", payload, owner, key).statusCode()).isEqualTo(201);
        assertThat(send("POST", "/issues", payload, owner, key).headers().firstValue("Idempotent-Replayed"))
                .contains("true");
        assertThat(issues("completion-failure")).isEqualTo(1);
    }

    @Test
    void clientErrorsAreRememberedToo() throws Exception {
        String key = UUID.randomUUID().toString();
        HttpResponse<String> first = send("POST", "/issues", Map.of("projectId", project, "title", " "), owner, key);
        HttpResponse<String> again = send("POST", "/issues", Map.of("projectId", project, "title", " "), owner, key);
        assertThat(first.statusCode()).isEqualTo(400);
        assertThat(again.statusCode()).isEqualTo(400);
        assertThat(again.headers().firstValue("Idempotent-Replayed")).contains("true");
    }

    @Test
    void concurrentRequestsWithOneKeyRunOnce() throws Exception {
        String key = UUID.randomUUID().toString();
        int clients = 6;
        CyclicBarrier startLine = new CyclicBarrier(clients);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return send("POST", "/issues", Map.of("projectId", project, "title", "race"), owner, key);
                }));
            }
            for (Future<HttpResponse<String>> f : futures) {
                statuses.add(f.get(30, TimeUnit.SECONDS).statusCode());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(issues("race")).isEqualTo(1);
        assertThat(statuses).allMatch(s -> s == 201 || s == 409);
        assertThat(statuses).contains(201);
    }

    @Test
    void aDisconnectedDatabaseSessionDoesNotLeaveAnOrphanedKey() throws Exception {
        String key = UUID.randomUUID().toString();
        var payload = Map.of("projectId", project, "title", "interrupted");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            var first = transactions.execute(status -> {
                jdbc.execute("LOCK TABLE issues IN SHARE MODE");
                var interrupted = pool.submit(() -> send("POST", "/issues", payload, owner, key));
                int pid = waitingIssueInsert();
                try {
                    var competing = send("POST", "/issues", payload, owner, key);
                    assertThat(competing.statusCode()).isEqualTo(409);
                    assertThat(competing.headers().firstValue("Retry-After")).contains("1");
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                assertThat(jdbc.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, pid)).isTrue();
                return interrupted;
            });
            assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isBetween(500, 599);
        }
        assertThat(issues("interrupted")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", Integer.class,
                key)).isZero();

        var retry = send("POST", "/issues", payload, owner, key);
        assertThat(retry.statusCode()).isEqualTo(201);
        var replay = send("POST", "/issues", payload, owner, key);
        assertThat(replay.body()).isEqualTo(retry.body());
        assertThat(replay.headers().firstValue("Idempotent-Replayed")).contains("true");
        assertThat(issues("interrupted")).isEqualTo(1);
    }

    private int waitingIssueInsert() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            List<Integer> pids = jdbc.queryForList("""
                    SELECT pid FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                    AND query ILIKE '%insert into issues%'
                    """, Integer.class);
            if (!pids.isEmpty()) {
                return pids.getFirst();
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        throw new AssertionError("The first request never reached the issue insert");
    }

    @Test
    void invalidKeysAreRejectedAndReadsAndPublicRoutesIgnoreTheHeader() throws Exception {
        HttpResponse<String> bad = send("POST", "/issues", Map.of("projectId", project, "title", "k"), owner,
                "x".repeat(256));
        assertThat(bad.statusCode()).isEqualTo(400);
        assertThat(error(bad)).isEqualTo("invalid_idempotency_key");

        String key = UUID.randomUUID().toString();
        String email = "idem-l-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "L"), null, null);
        String token1 = objectMapper.readTree(send("POST", "/auth/login", Map.of("email", email, "password",
                "s3cret1234"), null, key).body()).get("refreshToken").asString();
        String token2 = objectMapper.readTree(send("POST", "/auth/login", Map.of("email", email, "password",
                "s3cret1234"), null, key).body()).get("refreshToken").asString();
        assertThat(token2).as("login never replays a stored response (it carries secrets)").isNotEqualTo(token1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", Integer.class,
                key)).isZero();
    }

    // --- helpers

    private int issues(String title) {
        return jdbc.queryForObject("SELECT count(*) FROM issues WHERE project_id = ? AND title = ?", Integer.class,
                project, title);
    }

    private String login(String email) throws Exception {
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "I"), null, null);
        return "Bearer " + objectMapper.readTree(send("POST", "/auth/login", Map.of("email", email, "password",
                "s3cret1234"), null, null).body()).get("accessToken").asString();
    }

    private HttpResponse<String> send(String method, String path, Object body, String bearer, String key)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .timeout(java.time.Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String id(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 299);
        return objectMapper.readTree(r.body()).get("id").asString();
    }

    private String error(HttpResponse<String> r) {
        return objectMapper.readTree(r.body()).get("error").asString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
