package com.nexus.api.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.model.DeploymentStep;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

/**
 * ROADMAP 8.2 / ADR-039: request -> outbox -> worker -> steps -> outcome, on the
 * real stack. The relay is off in tests: {@code relay.drainAll()} plays the
 * worker, delivering every due event - including the ones each step publishes -
 * until the pipeline stops. The RabbitMQ path: DeploymentMessagingIntegrationTest.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture")
class DeploymentIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private DeploymentRepository repository;

    @Autowired
    private TransactionTemplate transactions;

    private String owner;
    private String member;
    private String memberEmail;
    private String org;
    private String project;
    private String staging;
    private String production;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("o-" + UUID.randomUUID() + "@example.com");
        memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "dep-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "DEP",
                "visibility", "ORGANIZATION"), owner));
        staging = id(call(post(envs()), Map.of("name", "staging", "tier", "STAGING"), owner));
        production = id(call(post(envs()), Map.of("name", "production", "tier", "PRODUCTION"), owner));
        relay.drainAll();   // environment events: nothing to do with deployments
    }

    @Test
    void aDeploymentRunsEveryStepAndSucceeds() throws Exception {
        MockHttpServletResponse accepted = call(post(deployments(staging)), Map.of("release", "1.4.2"), member);
        assertThat(accepted.getStatus()).isEqualTo(202);
        assertThat(json(accepted).get("status").asString()).isEqualTo("QUEUED");
        String id = json(accepted).get("id").asString();

        relay.drainAll();

        JsonNode detail = detail(id);
        assertThat(detail.get("deployment").get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(detail.get("deployment").get("startedAt").isNull()).isFalse();
        assertThat(detail.get("deployment").get("finishedAt").isNull()).isFalse();
        assertThat(timeline(detail)).containsExactly("QUEUED", "BUILDING", "TESTING", "DEPLOYING", "VERIFYING",
                "SUCCEEDED");
        // Audited on behalf of the requester, in the tenant, without the release text.
        List<Map<String, Object>> audit = jdbc.queryForList("SELECT type, actor_id, tenant_id, metadata::text AS m "
                + "FROM audit_events WHERE resource_id = ?::uuid ORDER BY occurred_at", id);
        assertThat(audit).extracting(r -> r.get("type")).containsExactly("DEPLOYMENT_REQUESTED",
                "DEPLOYMENT_STATUS_CHANGED", "DEPLOYMENT_STATUS_CHANGED", "DEPLOYMENT_STATUS_CHANGED",
                "DEPLOYMENT_STATUS_CHANGED", "DEPLOYMENT_STATUS_CHANGED");
        assertThat(audit).allSatisfy(r -> {
            assertThat(r.get("actor_id").toString()).isEqualTo(userId(memberEmail).toString());
            assertThat(r.get("tenant_id").toString()).isEqualTo(org);
            assertThat((String) r.get("m")).doesNotContain("1.4.2");
        });
    }

    @Test
    void aFailureBeforeTheEnvironmentWasTouchedNeverRollsBack() throws Exception {
        succeed(staging, "1.0.0");
        JsonNode failed = run(staging, "1.1.0+fail-test");
        assertThat(failed.get("deployment").get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("deployment").get("failedStep").asString()).isEqualTo("TEST");
        assertThat(failed.get("deployment").get("rollbackTargetId").isNull()).isTrue();
        assertThat(timeline(failed)).containsExactly("QUEUED", "BUILDING", "TESTING", "FAILED");
    }

    @Test
    void aFailedVerificationRollsBackToTheLastSuccessfulRelease() throws Exception {
        String good = succeed(staging, "1.0.0");
        JsonNode rolledBack = run(staging, "1.1.0+fail-verify");
        assertThat(rolledBack.get("deployment").get("status").asString()).isEqualTo("ROLLED_BACK");
        assertThat(rolledBack.get("deployment").get("failedStep").asString()).isEqualTo("VERIFY");
        assertThat(rolledBack.get("deployment").get("rollbackTargetId").asString()).isEqualTo(good);
        assertThat(timeline(rolledBack)).containsExactly("QUEUED", "BUILDING", "TESTING", "DEPLOYING", "VERIFYING",
                "ROLLING_BACK", "ROLLED_BACK");
    }

    @Test
    void theRollbackTargetSkipsFailedDeployments() throws Exception {
        String good = succeed(staging, "1.0.0");
        assertThat(run(staging, "1.1.0+fail-test").get("deployment").get("status").asString()).isEqualTo("FAILED");
        JsonNode rolledBack = run(staging, "1.2.0+fail-verify");
        assertThat(rolledBack.get("deployment").get("rollbackTargetId").asString())
                .as("the last SUCCESSFUL release, not the last one").isEqualTo(good);
    }

    /** Exactly one writer wins a status: the UPDATE is conditioned on the status it moves FROM. */
    @Test
    void aTransitionFromAStatusTheDeploymentIsNoLongerInChangesNothing() throws Exception {
        String id = json(call(post(deployments(staging)), Map.of("release", "1.0.0"), member)).get("id").asString();
        boolean moved = transactions.execute(s -> repository.transition(UUID.fromString(id), DeploymentStatus.BUILDING,
                DeploymentStatus.FAILED, DeploymentStep.BUILD, null, java.time.Instant.now()));
        assertThat(moved).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM deployments WHERE id = ?::uuid", String.class, id))
                .isEqualTo("QUEUED");
        assertThat(count("SELECT count(*) FROM deployment_transitions WHERE deployment_id = ?::uuid", id)).isEqualTo(1);
    }

    @Test
    void theFirstDeploymentHasNothingToRollBackTo() throws Exception {
        JsonNode failed = run(staging, "1.0.0+fail-deploy");
        assertThat(failed.get("deployment").get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("deployment").get("failedStep").asString()).isEqualTo("DEPLOY");
    }

    @Test
    void aFailedRollbackNeedsAHumanAndKeepsTheOriginalFailure() throws Exception {
        succeed(staging, "1.0.0");
        JsonNode broken = run(staging, "1.1.0+fail-deploy.fail-rollback");
        assertThat(broken.get("deployment").get("status").asString()).isEqualTo("ROLLBACK_FAILED");
        assertThat(broken.get("deployment").get("failedStep").asString()).as("the first failure").isEqualTo("DEPLOY");
    }

    @Test
    void oneDeploymentInFlightPerEnvironment() throws Exception {
        ok(call(post(deployments(staging)), Map.of("release", "1.0.0"), member));
        assertError(call(post(deployments(staging)), Map.of("release", "1.0.1"), member), 409,
                "deployment_in_progress");
        ok(call(post(deployments(production)), Map.of("release", "1.0.0"), owner));   // another environment
        relay.drainAll();
        ok(call(post(deployments(staging)), Map.of("release", "1.0.1"), member));     // finished: free again
    }

    @Test
    void productionNeedsProjectManageTheOtherTiersDoNot() throws Exception {
        assertError(call(post(deployments(production)), Map.of("release", "1.0.0"), member), 403, "forbidden");
        assertThat(count("SELECT count(*) FROM deployments WHERE environment_id = ?::uuid", production)).isZero();
        assertThat(call(post(deployments(staging)), Map.of("release", "1.0.0"), member).getStatus()).isEqualTo(202);
        assertThat(call(post(deployments(production)), Map.of("release", "1.0.0"), owner).getStatus()).isEqualTo(202);
    }

    @Test
    void promotionToProductionIsCheckedAfterProjectLock() throws Exception {
        try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var request = transactions.execute(status -> {
                jdbc.queryForObject("SELECT id FROM projects WHERE id = ?::uuid FOR NO KEY UPDATE", UUID.class, project);
                var pending = pool.submit(() -> call(post(deployments(staging)), Map.of("release", "1.0.0"), member));
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                boolean waiting = false;
                while (!waiting && System.nanoTime() < deadline) {
                    jdbc.execute("SELECT pg_stat_clear_snapshot()");
                    waiting = jdbc.queryForObject("""
                            SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                                AND query ILIKE '%archived_at IS NULL FOR NO KEY UPDATE%')
                            """, Boolean.class);
                    java.util.concurrent.locks.LockSupport.parkNanos(20_000_000L);
                }
                assertThat(waiting).as("request passed authorization and is waiting for project row").isTrue();
                jdbc.update("UPDATE environments SET tier = 'PRODUCTION' WHERE id = ?::uuid", staging);
                return pending;
            });
            int status = request.get(10, java.util.concurrent.TimeUnit.SECONDS).getStatus();
            assertThat(status).isEqualTo(403);
        }
    }

    @Test
    void archivedEnvironmentsAndProjectsCannotBeDeployedTo() throws Exception {
        ok(call(post(envs() + "/" + staging + "/archive"), null, owner));
        assertError(call(post(deployments(staging)), Map.of("release", "1"), owner), 409, "environment_archived");
        ok(call(post("/projects/" + project + "/archive"), null, owner));
        assertError(call(post(deployments(production)), Map.of("release", "1"), owner), 409, "project_archived");
        assertThat(count("SELECT count(*) FROM deployments WHERE project_id = ?::uuid", project)).isZero();
    }

    @Test
    void invalidReleasesAreRejectedWithoutEcho() throws Exception {
        MockHttpServletResponse bad = call(post(deployments(staging)), Map.of("release", "1.0 <b>"), member);
        assertError(bad, 400, "invalid_request");
        assertThat(bad.getContentAsString()).doesNotContain("<b>");
        assertError(call(post(deployments(staging)), Map.of(), member), 400, "validation_failed");
    }

    @Test
    void anEnvironmentOrDeploymentOfAnotherProjectIsNotFoundHere() throws Exception {
        String other = id(call(post("/projects"), Map.of("organizationId", org, "name", "Q", "key", "OTH",
                "visibility", "ORGANIZATION"), owner));
        String foreignEnv = id(call(post("/projects/" + other + "/environments"), Map.of("name", "s", "tier", "STAGING"),
                owner));
        assertError(call(post(deployments(foreignEnv)), Map.of("release", "1"), owner), 404, "environment_not_found");
        String foreignDeployment = json(call(post("/projects/" + other + "/environments/" + foreignEnv + "/deployments"),
                Map.of("release", "1"), owner)).get("id").asString();
        assertError(call(get("/projects/" + project + "/deployments/" + foreignDeployment), null, owner), 404,
                "deployment_not_found");
        assertError(call(post("/projects/" + project + "/deployments/" + foreignDeployment + "/cancel"), null, owner),
                404, "deployment_not_found");
    }

    @Test
    void theRequesterCancelsAndTheWorkerThenLeavesItAlone() throws Exception {
        String id = json(call(post(deployments(staging)), Map.of("release", "1.0.0"), member)).get("id").asString();
        JsonNode cancelled = json(call(post("/projects/" + project + "/deployments/" + id + "/cancel"), null, member));
        assertThat(cancelled.get("deployment").get("status").asString()).isEqualTo("CANCELLED");

        relay.drainAll();   // the DeploymentRequested event is still delivered: it must do nothing now

        JsonNode after = detail(id);
        assertThat(after.get("deployment").get("status").asString()).isEqualTo("CANCELLED");
        assertThat(timeline(after)).containsExactly("QUEUED", "CANCELLED");
        assertError(call(post("/projects/" + project + "/deployments/" + id + "/cancel"), null, member), 409,
                "deployment_finished");
        ok(call(post(deployments(staging)), Map.of("release", "1.0.1"), member));   // environment free again
    }

    @Test
    void onlyTheRequesterOrAManagerMayCancel() throws Exception {
        String otherEmail = "x-" + UUID.randomUUID() + "@example.com";
        String other = login(otherEmail);
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", otherEmail, "role", "MEMBER"), owner));
        String id = json(call(post(deployments(staging)), Map.of("release", "1.0.0"), member)).get("id").asString();
        assertError(call(post("/projects/" + project + "/deployments/" + id + "/cancel"), null, other), 403,
                "forbidden");
        assertThat(json(call(post("/projects/" + project + "/deployments/" + id + "/cancel"), null, owner))
                .get("deployment").get("status").asString()).isEqualTo("CANCELLED");
    }

    @Test
    void anIdempotentRetryOfTheRequestDeploysOnce() throws Exception {
        MockHttpServletResponse first = call(post(deployments(staging)).header("Idempotency-Key", "deploy-1"),
                Map.of("release", "1.0.0"), member);
        MockHttpServletResponse retry = call(post(deployments(staging)).header("Idempotency-Key", "deploy-1"),
                Map.of("release", "1.0.0"), member);
        assertThat(retry.getStatus()).isEqualTo(202);
        assertThat(json(retry).get("id")).isEqualTo(json(first).get("id"));
        assertThat(count("SELECT count(*) FROM deployments WHERE environment_id = ?::uuid", staging)).isEqualTo(1);
    }

    @Test
    void theHistoryIsPaginatedNewestFirstOnItsIndex() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ids.add(succeed(staging, "1.0." + i));
        }
        JsonNode first = json(call(get(deployments(staging) + "?limit=2"), null, member));
        assertThat(first.get("items")).extracting(n -> n.get("id").asString()).containsExactly(ids.get(2), ids.get(1));
        JsonNode second = json(call(get(deployments(staging) + "?limit=2&cursor=" + first.get("nextCursor").asString()),
                null, member));
        assertThat(second.get("items")).extracting(n -> n.get("id").asString()).containsExactly(ids.get(0));
        assertThat(second.get("nextCursor").isNull()).isTrue();

        // Realistic volume and fresh statistics, then EXPLAIN the SQL Hibernate really generated.
        jdbc.update("INSERT INTO deployments (id, organization_id, project_id, environment_id, release, status, "
                + "requested_by, created_at, finished_at) SELECT gen_random_uuid(), organization_id, project_id, "
                + "environment_id, 'bulk', 'FAILED', requested_by, now() - g * interval '1 minute', now() "
                + "FROM generate_series(1, 300) g, (SELECT * FROM deployments WHERE environment_id = ?::uuid LIMIT 1) d",
                staging);
        jdbc.execute("ANALYZE deployments");
        SqlCapture.clear();
        call(get(deployments(staging) + "?limit=1&cursor=" + first.get("nextCursor").asString()), null, member);
        String sql = SqlCapture.statements().stream()
                .filter(s -> s.contains("from deployments") && s.contains("order by"))
                .reduce((a, b) -> b).orElseThrow();
        String plan = explain(sql);
        assertThat(plan).as(plan).contains("idx_deployments_environment_created").doesNotContain("Sort");
    }

    // --- helpers

    private String explain(String hibernateSql) {
        assertThat(hibernateSql.chars().filter(c -> c == '?').count()).as(hibernateSql).isEqualTo(4);
        return jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder plan = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + hibernateSql)) {
                explain.setObject(1, UUID.fromString(staging));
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

    private String succeed(String environment, String release) throws Exception {
        JsonNode done = run(environment, release);
        assertThat(done.get("deployment").get("status").asString()).isEqualTo("SUCCEEDED");
        return done.get("deployment").get("id").asString();
    }

    private JsonNode run(String environment, String release) throws Exception {
        MockHttpServletResponse accepted = call(post(deployments(environment)), Map.of("release", release), owner);
        assertThat(accepted.getStatus()).as(accepted.getContentAsString()).isEqualTo(202);
        relay.drainAll();
        return detail(json(accepted).get("id").asString());
    }

    private JsonNode detail(String id) throws Exception {
        MockHttpServletResponse r = call(get("/projects/" + project + "/deployments/" + id), null, member);
        ok(r);
        return json(r);
    }

    private static List<String> timeline(JsonNode detail) {
        List<String> steps = new ArrayList<>();
        detail.get("timeline").forEach(s -> steps.add(s.get("to").asString()));
        return steps;
    }

    private String envs() {
        return "/projects/" + project + "/environments";
    }

    private String deployments(String environment) {
        return envs() + "/" + environment + "/deployments";
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private int count(String sql, String id) {
        return jdbc.queryForObject(sql, Integer.class, id);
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
        return "Bearer " + objectMapper.readTree(call(post("/auth/login"), Map.of("email", email, "password",
                "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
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
