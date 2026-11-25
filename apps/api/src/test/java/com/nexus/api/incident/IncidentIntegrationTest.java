package com.nexus.api.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.incident.application.service.AlertRuleService;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 8.3 / ADR-040. Tenant escape: TenantIsolationIntegrationTest. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture")
class IncidentIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private String owner;
    private String ownerEmail;
    private String member;
    private String memberEmail;
    private String org;
    private String project;
    private String production;
    private String staging;

    @BeforeEach
    void setUp() throws Exception {
        ownerEmail = "o-" + UUID.randomUUID() + "@example.com";
        owner = login(ownerEmail);
        memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        org = newOrganization(owner);
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        project = newProject(org, "INC", owner);
        production = id(call(post("/projects/" + project + "/environments"),
                Map.of("name", "production", "tier", "PRODUCTION"), owner));
        staging = id(call(post("/projects/" + project + "/environments"), Map.of("name", "staging", "tier", "STAGING"),
                owner));
    }

    // --- keys

    @Test
    void keysAreSequentialPerOrganizationAcrossItsProjects() throws Exception {
        String other = newProject(org, "OTH", owner);
        assertThat(open(project, "a", member).get("key").asString()).isEqualTo("INCIDENT-1");
        assertThat(open(other, "b", owner).get("key").asString()).isEqualTo("INCIDENT-2");
        assertThat(open(project, "c", member).get("key").asString()).isEqualTo("INCIDENT-3");
        String elsewhere = newProject(newOrganization(owner), "ELS", owner);
        assertThat(open(elsewhere, "d", owner).get("key").asString()).as("another organization").isEqualTo("INCIDENT-1");
    }

    @Test
    void concurrentOpensGetDistinctNumbersWithoutGaps() throws Exception {
        List<String> keys = concurrently(8, i -> json(call(post(incidents()), Map.of("title", "t" + i), member))
                .get("key").asString());
        assertThat(keys).doesNotHaveDuplicates().containsExactlyInAnyOrder("INCIDENT-1", "INCIDENT-2", "INCIDENT-3",
                "INCIDENT-4", "INCIDENT-5", "INCIDENT-6", "INCIDENT-7", "INCIDENT-8");
    }

    // --- workflow

    @Test
    void theWholeWorkflowStampsTimesAndKeepsATimeline() throws Exception {
        JsonNode incident = open(project, "Checkout errors", member);
        String id = incident.get("id").asString();
        assertThat(incident.get("status").asString()).isEqualTo("OPEN");
        assertThat(incident.get("severity").asString()).isEqualTo("SEV3");

        JsonNode ack = move(id, "ACKNOWLEDGED", 0, member);
        assertThat(ack.get("acknowledgedAt").isNull()).isFalse();
        assertThat(ack.get("allowedTransitions")).extracting(JsonNode::asString)
                .containsExactly("INVESTIGATING", "MITIGATED", "RESOLVED");
        move(id, "INVESTIGATING", 1, member);
        JsonNode mitigated = move(id, "MITIGATED", 2, owner);
        assertThat(mitigated.get("mitigatedAt").isNull()).isFalse();
        JsonNode regressed = move(id, "INVESTIGATING", 3, member);
        assertThat(regressed.get("mitigatedAt").isNull()).as("it came back: not mitigated any more").isTrue();
        move(id, "MITIGATED", 4, member);
        JsonNode resolved = move(id, "RESOLVED", 5, member);
        assertThat(resolved.get("resolvedAt").isNull()).isFalse();
        assertThat(resolved.get("allowedTransitions")).isEmpty();
        assertThat(resolved.get("acknowledgedAt").asString()).isEqualTo(ack.get("acknowledgedAt").asString());

        JsonNode timeline = json(call(get(incidents() + "/" + id + "/timeline"), null, member)).get("items");
        assertThat(timeline).extracting(e -> e.get("kind").asString() + ":" + e.get("to").asString())
                .containsExactly("OPENED:OPEN", "STATUS_CHANGED:ACKNOWLEDGED", "STATUS_CHANGED:INVESTIGATING",
                        "STATUS_CHANGED:MITIGATED", "STATUS_CHANGED:INVESTIGATING", "STATUS_CHANGED:MITIGATED",
                        "STATUS_CHANGED:RESOLVED");
        assertThat(timeline.get(3).get("actorId").asString()).as("the owner mitigated it")
                .isEqualTo(userId(ownerEmail).toString());
        assertThat(timeline.get(1).get("actorId").asString()).isEqualTo(userId(memberEmail).toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ?::uuid "
                + "AND type = 'INCIDENT_STATUS_CHANGED'", Integer.class, id)).isEqualTo(6);
    }

    @Test
    void illegalMovesAre409AndNameTheLegalOnes() throws Exception {
        String id = open(project, "x", member).get("id").asString();
        MockHttpServletResponse skip = call(post(incidents() + "/" + id + "/status"),
                Map.of("status", "MITIGATED", "expectedVersion", 0), member);
        assertError(skip, 409, "invalid_transition");
        assertThat(json(skip).get("currentStatus").asString()).isEqualTo("OPEN");
        assertThat(json(skip).get("allowed")).extracting(JsonNode::asString).containsExactly("ACKNOWLEDGED", "RESOLVED");

        move(id, "RESOLVED", 0, member);   // false alarm
        assertError(call(post(incidents() + "/" + id + "/status"), Map.of("status", "OPEN", "expectedVersion", 1),
                member), 409, "invalid_transition");
        assertThat(status(id)).isEqualTo("RESOLVED");
    }

    @Test
    void aStaleVersionIs409WithTheCurrentOneAndChangesNothing() throws Exception {
        String id = open(project, "x", member).get("id").asString();
        move(id, "ACKNOWLEDGED", 0, member);
        MockHttpServletResponse stale = call(post(incidents() + "/" + id + "/status"),
                Map.of("status", "RESOLVED", "expectedVersion", 0), owner);
        assertError(stale, 409, "version_conflict");
        assertThat(json(stale).get("currentVersion").asLong()).isEqualTo(1);
        assertThat(status(id)).isEqualTo("ACKNOWLEDGED");
        assertError(call(post(incidents() + "/" + id + "/status"), Map.of("status", "RESOLVED"), owner), 400,
                "validation_failed");
        assertError(call(post(incidents() + "/" + id + "/status"), Map.of("status", "DONE", "expectedVersion", 1),
                owner), 400, "invalid_request");
    }

    @Test
    void notesAreVerbatimAllowedAfterResolutionAndPaginated() throws Exception {
        String id = open(project, "x", member).get("id").asString();
        String html = "<script>alert(1)</script> & déjà vu";
        JsonNode note = json(call(post(incidents() + "/" + id + "/notes"), Map.of("text", html), member));
        assertThat(note.get("note").asString()).isEqualTo(html);
        move(id, "RESOLVED", 0, member);
        ok(call(post(incidents() + "/" + id + "/notes"), Map.of("text", "post-mortem: root cause..."), owner));
        assertError(call(post(incidents() + "/" + id + "/notes"), Map.of("text", "  "), member), 400, "invalid_request");
        assertError(call(post(incidents() + "/" + id + "/notes"), Map.of("text", "x".repeat(5001)), member), 400,
                "invalid_request");

        JsonNode first = json(call(get(incidents() + "/" + id + "/timeline?limit=2"), null, member));
        assertThat(first.get("items")).hasSize(2);
        JsonNode rest = json(call(get(incidents() + "/" + id + "/timeline?limit=2&cursor="
                + first.get("nextCursor").asString()), null, member));
        assertThat(rest.get("items")).extracting(e -> e.get("kind").asString()).containsExactly("STATUS_CHANGED", "NOTE");
        assertThat(rest.get("nextCursor").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ?::uuid "
                + "AND type = 'INCIDENT_NOTE_ADDED' AND metadata::text NOT LIKE '%script%'", Integer.class, id))
                .isEqualTo(2);
    }

    // --- rules and samples

    @Test
    void aBreachingSampleOpensOneIncidentUntilItIsResolved() throws Exception {
        String rule = rule(Map.of("metric", "error_rate", "comparator", "GT", "threshold", 5, "severity", "SEV1"));
        assertThat(sample("error_rate", "4.9", null)).isEmpty();
        assertThat(sample("latency_ms", "9000", null)).as("another metric").isEmpty();

        JsonNode opened = sample("Error_Rate", "7.2", production).get(0);
        assertThat(opened.get("newlyOpened").asBoolean()).isTrue();
        assertThat(opened.get("alertRuleId").asString()).isEqualTo(rule);
        String id = opened.get("incidentId").asString();
        JsonNode incident = json(call(get(incidents() + "/" + id), null, member));
        assertThat(incident.get("source").asString()).isEqualTo("METRIC_RULE");
        assertThat(incident.get("severity").asString()).isEqualTo("SEV1");
        assertThat(incident.get("openedBy").isNull()).isTrue();
        assertThat(incident.get("environmentId").asString()).isEqualTo(production);
        assertThat(incident.get("title").asString()).isEqualTo("error_rate GT 5.000000 (observed 7.200000)");
        JsonNode openedLine = json(call(get(incidents() + "/" + id + "/timeline"), null, member)).get("items").get(0);
        assertThat(openedLine.get("metricValue").decimalValue()).isEqualByComparingTo("7.2");
        assertThat(openedLine.get("actorId").asString()).as("who pushed the sample").isEqualTo(userId(memberEmail)
                .toString());

        JsonNode again = sample("error_rate", "9", production).get(0);
        assertThat(again.get("newlyOpened").asBoolean()).isFalse();
        assertThat(again.get("incidentId").asString()).isEqualTo(id);

        move(id, "RESOLVED", 0, member);
        JsonNode recurrence = sample("error_rate", "8", null).get(0);
        assertThat(recurrence.get("newlyOpened").asBoolean()).isTrue();
        assertThat(recurrence.get("incidentId").asString()).isNotEqualTo(id);
    }

    @Test
    void concurrentBreachingSamplesOpenOneIncidentAndBurnNoNumbers() throws Exception {
        rule(Map.of("metric", "error_rate", "comparator", "GTE", "threshold", 5, "severity", "SEV2"));
        List<String> ids = concurrently(8, i -> sample("error_rate", "6", null).get(0).get("incidentId").asString());
        assertThat(ids).containsOnly(ids.get(0));
        assertThat(jdbc.queryForObject("SELECT last_number FROM incident_counters WHERE organization_id = ?::uuid",
                Long.class, org)).isEqualTo(1);
    }

    /**
     * The race the rule lock exists for, made deterministic: a sample reads the rule as enabled, then
     * must WAIT on the rule row while someone disables it - and, once it gets the row, see it disabled.
     * Without the lock the sample would not wait (and open an incident); without the re-check under
     * the lock it would open one for a rule that is already off.
     */
    @Test
    void aSampleWaitsOnTheRuleAndSeesItDisabledUnderTheLock() throws Exception {
        String rule = rule(Map.of("metric", "error_rate", "comparator", "GT", "threshold", 5, "severity", "SEV1"));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> disabler = pool.submit(() -> transactions.executeWithoutResult(s -> {
                jdbc.queryForObject("SELECT id FROM alert_rules WHERE id = ?::uuid FOR UPDATE", UUID.class, rule);
                locked.countDown();
                await(release);
                jdbc.update("UPDATE alert_rules SET enabled = false WHERE id = ?::uuid", rule);
            }));
            await(locked);
            Future<JsonNode> sampling = pool.submit(() -> sample("error_rate", "50", null));
            awaitBlockedOnALock("%alert_rules%");
            release.countDown();
            disabler.get();
            assertThat(sampling.get()).as("the rule was disabled while the sample waited").isEmpty();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM incidents WHERE alert_rule_id = ?::uuid",
                    Integer.class, rule)).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void anAdminDemotedWhileWaitingForTheProjectCannotCreateARule() throws Exception {
        String adminEmail = "admin-" + UUID.randomUUID() + "@example.com";
        String admin = login(adminEmail);
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", adminEmail, "role", "ADMIN"), owner));
        UUID adminId = userId(adminEmail);

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            var pending = transactions.execute(status -> {
                jdbc.queryForObject("SELECT id FROM projects WHERE id = ?::uuid FOR NO KEY UPDATE", UUID.class, project);
                var request = pool.submit(() -> call(post(rules()),
                        Map.of("metric", "error_rate", "comparator", "GT", "threshold", 5, "severity", "SEV1"), admin));
                try {
                    awaitBlockedOnALock("%archived_at IS NULL FOR NO KEY UPDATE%");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                jdbc.update("UPDATE organization_members SET role_id = (SELECT id FROM roles WHERE name = 'MEMBER') "
                        + "WHERE organization_id = ?::uuid AND user_id = ?", org, adminId);
                return request;
            });
            assertError(pending.get(10, java.util.concurrent.TimeUnit.SECONDS), 403, "forbidden");
        }
    }

    @Test
    void aBreachingSampleCannotOpenAnIncidentWhenArchiveWinsTheProjectLock() throws Exception {
        String rule = rule(Map.of("metric", "error_rate", "comparator", "GT", "threshold", 5, "severity", "SEV1"));
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            var pending = transactions.execute(status -> {
                jdbc.queryForObject("SELECT id FROM projects WHERE id = ?::uuid FOR NO KEY UPDATE", UUID.class, project);
                var request = pool.submit(() -> call(post("/projects/" + project + "/metric-samples"),
                        Map.of("metric", "error_rate", "value", 8), member));
                try {
                    awaitBlockedOnALock("%archived_at IS NULL FOR NO KEY UPDATE%");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                jdbc.update("UPDATE projects SET archived_at = now() WHERE id = ?::uuid", project);
                return request;
            });
            assertError(pending.get(10, java.util.concurrent.TimeUnit.SECONDS), 409, "project_archived");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM incidents WHERE alert_rule_id = ?::uuid",
                Integer.class, rule)).isZero();
    }

    private void awaitBlockedOnALock(String queryPattern) throws InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND query ILIKE ?", Integer.class, queryPattern);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("No request waited for a lock in query matching " + queryPattern);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new AssertionError("timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void environmentScopedAndDisabledRules() throws Exception {
        String prodRule = rule(Map.of("metric", "error_rate", "comparator", "GT", "threshold", 5, "severity", "SEV1",
                "environmentId", production));
        assertThat(sample("error_rate", "50", staging)).isEmpty();
        assertThat(sample("error_rate", "50", null)).isEmpty();
        JsonNode disabled = json(call(post(rules() + "/" + prodRule + "/disable"), null, owner));
        assertThat(disabled.get("enabled").asBoolean()).isFalse();
        ok(call(post(rules() + "/" + prodRule + "/disable"), null, owner));   // idempotent
        assertThat(sample("error_rate", "50", production)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ?::uuid "
                + "AND type = 'ALERT_RULE_DISABLED'", Integer.class, prodRule)).isEqualTo(1);
    }

    @Test
    void rulesNeedProjectManageAndIncidentsDoNot() throws Exception {
        Map<String, Object> body = Map.of("metric", "m", "comparator", "GT", "threshold", 1, "severity", "SEV4");
        assertError(call(post(rules()), body, member), 403, "forbidden");
        String rule = rule(body);
        assertError(call(post(rules() + "/" + rule + "/disable"), null, member), 403, "forbidden");
        assertThat(json(call(get(rules()), null, member))).hasSize(1);
        assertThat(sample("m", "2", null)).hasSize(1);   // members push samples, open and handle incidents
    }

    @Test
    void ruleLimitIsCountedDisabledIncluded() throws Exception {
        String rule = rule(Map.of("metric", "m0", "comparator", "GT", "threshold", 1, "severity", "SEV4"));
        ok(call(post(rules() + "/" + rule + "/disable"), null, owner));
        jdbc.update("INSERT INTO alert_rules (id, organization_id, project_id, metric, comparator, threshold, severity, "
                + "created_by) SELECT gen_random_uuid(), organization_id, project_id, 'bulk', 'GT', 1, 'SEV4', created_by "
                + "FROM alert_rules, generate_series(1, ?) WHERE id = ?::uuid", AlertRuleService.MAX_PER_PROJECT - 1, rule);
        assertError(call(post(rules()), Map.of("metric", "m1", "comparator", "GT", "threshold", 1, "severity", "SEV4"),
                owner), 409, "alert_rule_limit_reached");
    }

    @Test
    void invalidRulesAndSamplesAre400WithoutEcho() throws Exception {
        MockHttpServletResponse badMetric = call(post(rules()), Map.of("metric", "err rate<b>", "comparator", "GT",
                "threshold", 1, "severity", "SEV1"), owner);
        assertError(badMetric, 400, "invalid_request");
        assertThat(badMetric.getContentAsString()).doesNotContain("<b>");
        assertError(call(post(rules()), Map.of("metric", "m", "comparator", "ABOVE", "threshold", 1, "severity", "SEV1"),
                owner), 400, "invalid_request");
        assertError(call(post(rules()), Map.of("metric", "m", "comparator", "GT", "threshold", 1, "severity", "P1"),
                owner), 400, "invalid_request");
        assertError(call(post(rules()), Map.of("metric", "m", "comparator", "GT", "severity", "SEV1"), owner), 400,
                "validation_failed");
        assertError(call(post("/projects/" + project + "/metric-samples"), Map.of("metric", "m", "value", "1e20"),
                member), 400, "invalid_request");
    }

    @Test
    void environmentsOfAnotherProjectAreRejected() throws Exception {
        String other = newProject(org, "OTH", owner);
        String foreignEnv = id(call(post("/projects/" + other + "/environments"), Map.of("name", "p", "tier", "STAGING"),
                owner));
        assertError(call(post(incidents()), Map.of("title", "t", "environmentId", foreignEnv), member), 400,
                "invalid_request");
        assertError(call(post(rules()), Map.of("metric", "m", "comparator", "GT", "threshold", 1, "severity", "SEV1",
                "environmentId", foreignEnv), owner), 400, "invalid_request");
        assertError(call(post("/projects/" + project + "/metric-samples"), Map.of("metric", "m", "value", 1,
                "environmentId", foreignEnv), member), 400, "invalid_request");
        String foreignIncident = open(other, "t", owner).get("id").asString();
        assertError(call(get(incidents() + "/" + foreignIncident), null, owner), 404, "incident_not_found");
        assertError(call(post(incidents() + "/" + foreignIncident + "/notes"), Map.of("text", "x"), owner), 404,
                "incident_not_found");
    }

    @Test
    void privateAndArchivedProjects() throws Exception {
        String secret = id(call(post("/projects"), Map.of("organizationId", org, "name", "S", "key", "SEC"), owner));
        assertError(call(post("/projects/" + secret + "/incidents"), Map.of("title", "t"), member), 404,
                "project_not_found");
        String id = open(project, "before archive", member).get("id").asString();
        ok(call(post("/projects/" + project + "/archive"), null, owner));
        assertError(call(post(incidents()), Map.of("title", "t"), member), 409, "project_archived");
        assertError(call(post("/projects/" + project + "/metric-samples"), Map.of("metric", "m", "value", 1), member),
                409, "project_archived");
        assertError(call(post(incidents() + "/" + id + "/status"), Map.of("status", "ACKNOWLEDGED",
                "expectedVersion", 0), member), 409, "project_archived");
        assertThat(json(call(get(incidents() + "/" + id), null, member)).get("status").asString()).isEqualTo("OPEN");
    }

    // --- listings

    @Test
    void listsAreNewestFirstPaginatedAndCanHideResolvedOnes() throws Exception {
        String first = open(project, "1", member).get("id").asString();
        String second = open(project, "2", member).get("id").asString();
        String third = open(project, "3", member).get("id").asString();
        move(second, "RESOLVED", 0, member);

        JsonNode page = json(call(get(incidents() + "?limit=2"), null, member));
        assertThat(ids(page)).containsExactly(third, second);
        assertThat(ids(json(call(get(incidents() + "?limit=2&cursor=" + page.get("nextCursor").asString()), null,
                member)))).containsExactly(first);
        assertThat(ids(json(call(get(incidents() + "?unresolvedOnly=true"), null, member)))).containsExactly(third, first);
        assertError(call(get(incidents() + "?unresolvedOnly=true&cursor=" + page.get("nextCursor").asString()), null,
                member), 400, "invalid_cursor");

        jdbc.update("INSERT INTO incidents (id, organization_id, project_id, number, title, severity, status, source, "
                + "opened_by, opened_at, updated_at) SELECT gen_random_uuid(), organization_id, project_id, 1000 + g, "
                + "'bulk', 'SEV4', 'OPEN', 'MANUAL', opened_by, now() - g * interval '1 minute', now() "
                + "FROM generate_series(1, 300) g, (SELECT * FROM incidents WHERE id = ?::uuid) i", first);
        jdbc.execute("ANALYZE incidents");
        assertThat(planOf(incidents() + "?limit=1&cursor=" + page.get("nextCursor").asString()))
                .contains("idx_incidents_project_opened").doesNotContain("Sort");
        String unresolvedCursor = json(call(get(incidents() + "?unresolvedOnly=true&limit=1"), null, member))
                .get("nextCursor").asString();
        assertThat(planOf(incidents() + "?unresolvedOnly=true&limit=1&cursor=" + unresolvedCursor))
                .contains("idx_incidents_project_unresolved_opened").doesNotContain("Sort");
    }

    // --- helpers

    private String planOf(String url) throws Exception {
        SqlCapture.clear();
        ok(call(get(url), null, member));
        String sql = SqlCapture.statements().stream().filter(s -> s.contains("from incidents") && s.contains("order by"))
                .reduce((a, b) -> b).orElseThrow();
        assertThat(sql.chars().filter(c -> c == '?').count()).as(sql).isEqualTo(4);
        return jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder plan = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + sql)) {
                explain.setObject(1, UUID.fromString(project));
                explain.setObject(2, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
                explain.setObject(3, UUID.randomUUID());
                explain.setInt(4, 2);
                try (ResultSet rs = explain.executeQuery()) {
                    while (rs.next()) {
                        plan.append(rs.getString(1)).append('\n');
                    }
                }
            } finally {
                try (Statement st = connection.createStatement()) {
                    st.execute("RESET enable_seqscan");
                }
            }
            return plan.toString();
        });
    }

    private interface Task<T> {
        T run(int i) throws Exception;
    }

    private static <T> List<T> concurrently(int n, Task<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    go.await();
                    return task.run(index);
                }));
            }
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private JsonNode open(String inProject, String title, String bearer) throws Exception {
        MockHttpServletResponse r = call(post("/projects/" + inProject + "/incidents"), Map.of("title", title), bearer);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return json(r);
    }

    private JsonNode move(String id, String to, long version, String bearer) throws Exception {
        MockHttpServletResponse r = call(post(incidents() + "/" + id + "/status"),
                Map.of("status", to, "expectedVersion", version), bearer);
        ok(r);
        return json(r);
    }

    private String rule(Map<String, Object> body) throws Exception {
        MockHttpServletResponse r = call(post(rules()), body, owner);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return json(r).get("id").asString();
    }

    private JsonNode sample(String metric, String value, String environmentId) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("metric", metric, "value", new java.math.BigDecimal(value)));
        if (environmentId != null) {
            body.put("environmentId", environmentId);
        }
        MockHttpServletResponse r = call(post("/projects/" + project + "/metric-samples"), body, member);
        ok(r);
        return json(r).get("triggered");
    }

    private String status(String id) {
        return jdbc.queryForObject("SELECT status FROM incidents WHERE id = ?::uuid", String.class, id);
    }

    private static List<String> ids(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.get("items").forEach(i -> ids.add(i.get("id").asString()));
        return ids;
    }

    private String incidents() {
        return "/projects/" + project + "/incidents";
    }

    private String rules() {
        return "/projects/" + project + "/alert-rules";
    }

    private String newOrganization(String bearer) throws Exception {
        return id(call(post("/organizations"), Map.of("name", "A", "slug", "inc-" + UUID.randomUUID().toString()
                .substring(0, 8)), bearer));
    }

    private String newProject(String organization, String key, String bearer) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", organization, "name", key, "key", key,
                "visibility", "ORGANIZATION"), bearer));
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private void assertError(MockHttpServletResponse r, int status, String code) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        assertThat(json(r).get("error").asString()).isEqualTo(code);
    }

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        return objectMapper.readTree(r.getContentAsString());
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "A"), null);
        String bearer = "Bearer " + objectMapper.readTree(call(post("/auth/login"), Map.of("email", email, "password",
                "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
        return bearer;
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, String bearer)
            throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private static void ok(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
    }

    private String id(MockHttpServletResponse r) throws Exception {
        ok(r);
        return objectMapper.readTree(r.getContentAsString()).get("id").asString();
    }
}
