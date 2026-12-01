package com.nexus.api.automation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.automation.application.service.AutomationConsumer;
import com.nexus.api.automation.application.service.AutomationService;
import com.nexus.api.deployment.application.event.DeploymentStatusChanged;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 8.5 / ADR-042 on the real stack: deployments finish through the worker,
 * events flow through the outbox ({@code relay.drainAll()} plays the relay), and
 * automations act. Tenant escape: TenantIsolationIntegrationTest.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AutomationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private AutomationConsumer consumer;

    @Autowired
    private TransactionTemplate transactions;

    private String owner;
    private String member;
    private String org;
    private String project;
    private String production;
    private String staging;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("o-" + UUID.randomUUID() + "@example.com");
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "au-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "AUT",
                "visibility", "ORGANIZATION"), owner));
        production = id(call(post(path("/environments")), Map.of("name", "production", "tier", "PRODUCTION"), owner));
        staging = id(call(post(path("/environments")), Map.of("name", "staging", "tier", "STAGING"), owner));
        relay.drainAll();
    }

    @Test
    void aFailedDeploymentOpensAnIncidentAndTheIncidentGetsItsRunbookNote() throws Exception {
        String opener = automation(Map.of("name", "page on prod failures", "trigger", "DEPLOYMENT_FINISHED",
                "statuses", List.of("FAILED", "ROLLBACK_FAILED"), "environmentId", production, "severity", "SEV1"));
        String runbook = automation(Map.of("name", "runbook", "trigger", "INCIDENT_OPENED", "minSeverity", "SEV2",
                "note", "Runbook: https://runbooks.example/deploys <check the canary>"));

        deploy(production, "2.0.0+fail-test");

        JsonNode incidents = json(call(get(path("/incidents")), null, member)).get("items");
        assertThat(incidents).hasSize(1);
        JsonNode incident = incidents.get(0);
        assertThat(incident.get("source").asString()).isEqualTo("AUTOMATION");
        assertThat(incident.get("automationId").asString()).isEqualTo(opener);
        assertThat(incident.get("severity").asString()).isEqualTo("SEV1");
        assertThat(incident.get("environmentId").asString()).isEqualTo(production);
        assertThat(incident.get("openedBy").isNull()).isTrue();
        assertThat(incident.get("title").asString()).isEqualTo("Deployment FAILED (automation: page on prod failures)");

        // The chain: the automation-opened incident fired INCIDENT_OPENED, and the runbook note landed (verbatim).
        JsonNode timeline = json(call(get(path("/incidents/" + incident.get("id").asString() + "/timeline")), null,
                member)).get("items");
        assertThat(timeline).extracting(e -> e.get("kind").asString()).containsExactly("OPENED", "NOTE");
        assertThat(timeline.get(1).get("note").asString()).isEqualTo("Runbook: https://runbooks.example/deploys "
                + "<check the canary>");

        JsonNode openerRuns = json(call(get(path("/automations/" + opener + "/runs")), null, member)).get("items");
        assertThat(openerRuns).hasSize(1);
        assertThat(openerRuns.get(0).get("outcome").asString()).isEqualTo("DONE");
        assertThat(openerRuns.get(0).get("incidentId").asString()).isEqualTo(incident.get("id").asString());
        assertThat(json(call(get(path("/automations/" + runbook + "/runs")), null, member)).get("items")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE type = 'AUTOMATION_RAN' "
                + "AND tenant_id = ?::uuid", Integer.class, org)).isEqualTo(2);
    }

    @Test
    void conditionsFilterStatusesEnvironmentsAndSeverity() throws Exception {
        automation(Map.of("name", "prod failures", "trigger", "DEPLOYMENT_FINISHED", "statuses", List.of("FAILED"),
                "environmentId", production, "severity", "SEV2"));
        automation(Map.of("name", "sev1 only", "trigger", "INCIDENT_OPENED", "minSeverity", "SEV1", "note", "n"));
        deploy(production, "1.0.0");                 // SUCCEEDED: not in statuses
        deploy(staging, "1.0.1+fail-build");         // FAILED, but in staging
        assertThat(json(call(get(path("/incidents")), null, member)).get("items")).isEmpty();

        deploy(production, "1.0.2+fail-build");      // FAILED in production: opens a SEV2
        JsonNode incident = json(call(get(path("/incidents")), null, member)).get("items").get(0);
        JsonNode timeline = json(call(get(path("/incidents/" + incident.get("id").asString() + "/timeline")), null,
                member)).get("items");
        assertThat(timeline).as("SEV2 is not at least SEV1: no note").hasSize(1);
    }

    @Test
    void aRedeliveredEventActsOnce() throws Exception {
        String opener = automation(Map.of("name", "any", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3"));
        DeploymentStatusChanged finished = new DeploymentStatusChanged(UUID.fromString(org), UUID.fromString(project),
                UUID.fromString(production), UUID.randomUUID(), "VERIFYING", "FAILED", "VERIFY", Instant.now());
        UUID eventId = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {   // what ProcessedEvents would also stop: the claim is the safety net under it
            transactions.executeWithoutResult(s -> consumer.consume(finished, eventId));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM incidents WHERE automation_id = ?::uuid", Integer.class,
                opener)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM automation_runs WHERE automation_id = ?::uuid",
                Integer.class, opener)).isEqualTo(1);
        // A second action would now be a note, not a second incident (ADR-075).
        assertThat(timelineKinds(opener)).containsExactly("OPENED");
    }

    /** ADR-075. */
    @Test
    void repeatedFailuresBecomeNotesUntilTheIncidentIsResolvedAndOnlyInTheSameEnvironment() throws Exception {
        String opener = automation(Map.of("name", "any", "trigger", "DEPLOYMENT_FINISHED",
                "statuses", List.of("FAILED"), "severity", "SEV2"));
        String other = automation(Map.of("name", "other", "trigger", "DEPLOYMENT_FINISHED",
                "statuses", List.of("FAILED"), "severity", "SEV4"));
        automation(Map.of("name", "runbook", "trigger", "INCIDENT_OPENED", "minSeverity", "SEV2", "note", "Read it"));
        // A manual incident in the same place is never reused.
        ok(call(post(path("/incidents")), Map.of("title", "Manual", "environmentId", staging), member));
        relay.drainAll();

        deploy(staging, "1.0.0+fail-build");
        deploy(staging, "1.0.1+fail-build");

        assertThat(incidentsOf(opener)).isEqualTo(1);
        assertThat(incidentsOf(other)).as("another automation has its own incident").isEqualTo(1);
        assertThat(timelineKinds(opener)).as("the runbook note comes once").containsExactly("OPENED", "NOTE", "NOTE");
        assertThat(jdbc.queryForList("SELECT note FROM incident_timeline t JOIN incidents i ON i.id = t.incident_id "
                + "WHERE i.automation_id = ?::uuid AND kind = 'NOTE' ORDER BY occurred_at, t.id", String.class, opener))
                .containsExactly("Read it", "It happened again: Deployment FAILED (automation: any)");
        JsonNode runs = json(call(get(path("/automations/" + opener + "/runs")), null, member)).get("items");
        assertThat(runs).hasSize(2);
        assertThat(runs.get(0).get("outcome").asString()).isEqualTo("DONE");
        assertThat(runs.get(0).get("incidentId").asString()).isEqualTo(runs.get(1).get("incidentId").asString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE type = 'INCIDENT_NOTE_ADDED' "
                + "AND resource_id = ?::uuid", Integer.class, runs.get(0).get("incidentId").asString())).isEqualTo(2);

        deploy(production, "1.0.0+fail-build");
        assertThat(incidentsOf(opener)).as("another environment").isEqualTo(2);

        String first = runs.get(0).get("incidentId").asString();
        ok(call(post(path("/incidents/" + first + "/status")), Map.of("status", "RESOLVED", "expectedVersion", 0), member));
        deploy(staging, "1.0.2+fail-build");
        assertThat(incidentsOf(opener)).as("resolved: the next failure is a new incident").isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT status FROM incidents WHERE id = ?::uuid", String.class, first))
                .isEqualTo("RESOLVED");
    }

    /** ADR-075: no unique index backs this, only the project row lock. */
    @Test
    void simultaneousFailuresOpenOneIncidentAndLoseNothing() throws Exception {
        String opener = automation(Map.of("name", "any", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3"));
        int failures = 6;
        var start = new java.util.concurrent.CyclicBarrier(failures);
        try (var pool = Executors.newFixedThreadPool(failures)) {
            var pending = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < failures; i++) {
                pending.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    transactions.executeWithoutResult(s -> consumer.consume(new DeploymentStatusChanged(
                            UUID.fromString(org), UUID.fromString(project), UUID.fromString(production),
                            UUID.randomUUID(), "VERIFYING", "FAILED", "VERIFY", Instant.now()), UUID.randomUUID()));
                    return null;
                }));
            }
            for (var one : pending) {
                one.get(30, TimeUnit.SECONDS);
            }
        }
        assertThat(incidentsOf(opener)).isEqualTo(1);
        assertThat(timelineKinds(opener)).hasSize(failures).containsOnlyOnce("OPENED");
    }

    @Test
    void disabledAutomationsDoNothingAndTogglesAreIdempotent() throws Exception {
        String opener = automation(Map.of("name", "any", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3"));
        assertThat(json(call(post(path("/automations/" + opener + "/disable")), null, owner)).get("enabled").asBoolean())
                .isFalse();
        ok(call(post(path("/automations/" + opener + "/disable")), null, owner));
        deploy(staging, "1.0.0+fail-build");
        assertThat(json(call(get(path("/incidents")), null, member)).get("items")).isEmpty();
        assertThat(json(call(post(path("/automations/" + opener + "/enable")), null, owner)).get("enabled").asBoolean())
                .isTrue();
        deploy(staging, "1.0.1+fail-build");
        assertThat(json(call(get(path("/incidents")), null, member)).get("items")).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ?::uuid "
                + "AND type = 'AUTOMATION_DISABLED'", Integer.class, opener)).isEqualTo(1);
    }

    @Test
    void anArchivedProjectIsSkippedWithAReasonAndNothingIsWritten() throws Exception {
        String opener = automation(Map.of("name", "any", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3"));
        ok(call(post(path("/environments/" + staging + "/deployments")), Map.of("release", "1.0.0+fail-build"), owner));
        ok(call(post("/projects/" + project + "/archive"), null, owner));
        relay.drainAll();   // the deployment fails in an archived project
        JsonNode run = json(call(get(path("/automations/" + opener + "/runs")), null, member)).get("items").get(0);
        assertThat(run.get("outcome").asString()).isEqualTo("SKIPPED");
        assertThat(run.get("reason").asString()).isEqualTo("project_archived");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM incidents WHERE project_id = ?::uuid", Integer.class,
                project)).isZero();
    }

    @Test
    void automationSkipsWhenArchiveWinsTheProjectLock() throws Exception {
        String opener = automation(Map.of("name", "any", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3"));
        DeploymentStatusChanged event = new DeploymentStatusChanged(UUID.fromString(org), UUID.fromString(project),
                UUID.fromString(production), UUID.randomUUID(), "VERIFYING", "FAILED", "VERIFY", Instant.now());
        UUID eventId = UUID.randomUUID();
        whileProjectIsLocked(() -> {
            transactions.executeWithoutResult(status -> consumer.consume(event, eventId));
            return null;
        }, () -> jdbc.update("UPDATE projects SET archived_at = now() WHERE id = ?::uuid", project));

        JsonNode runs = json(call(get(path("/automations/" + opener + "/runs")), null, member)).get("items");
        assertThat(runs).hasSize(1);
        assertThat(runs.get(0).get("outcome").asString()).isEqualTo("SKIPPED");
        assertThat(runs.get(0).get("reason").asString()).isEqualTo("project_archived");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM incidents WHERE automation_id = ?::uuid",
                Integer.class, opener)).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void demotedAdminCannotCreateOrEnableWhileWaitingForProject(boolean enable) throws Exception {
        String email = "admin-" + UUID.randomUUID() + "@example.com";
        String admin = login(email);
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", email, "role", "ADMIN"), owner));
        Map<String, Object> definition = Map.of("name", "runbook", "trigger", "INCIDENT_OPENED", "note", "Check logs");
        String target = path("/automations");
        if (enable) {
            String id = automation(definition);
            ok(call(post(target + "/" + id + "/disable"), null, owner));
            target += "/" + id + "/enable";
        }
        String endpoint = target;
        var response = whileProjectIsLocked(() -> call(post(endpoint), enable ? null : definition, admin),
                () -> jdbc.update("UPDATE organization_members SET role_id = (SELECT id FROM roles WHERE name = 'MEMBER') "
                        + "WHERE organization_id = ?::uuid AND user_id = (SELECT id FROM users WHERE email = ?)",
                        org, email));
        assertError(response, 403, "forbidden");
    }

    private <T> T whileProjectIsLocked(java.util.concurrent.Callable<T> operation, Runnable change) throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var pending = transactions.execute(status -> {
                jdbc.queryForObject("SELECT id FROM projects WHERE id = ?::uuid FOR NO KEY UPDATE", UUID.class, project);
                var request = pool.submit(operation);
                awaitProjectLockWaiter();
                change.run();
                return request;
            });
            return pending.get(10, TimeUnit.SECONDS);
        }
    }

    private void awaitProjectLockWaiter() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            Boolean waiting = jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                        AND query ILIKE '%archived_at IS NULL FOR NO KEY UPDATE%')
                    """, Boolean.class);
            if (Boolean.TRUE.equals(waiting)) {
                return;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        throw new AssertionError("No operation waited for the active project lock");
    }

    @Test
    void managingNeedsProjectManageAndValidDefinitions() throws Exception {
        Map<String, Object> valid = Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3");
        assertError(call(post(path("/automations")), valid, member), 403, "forbidden");
        String id = automation(valid);
        assertError(call(post(path("/automations/" + id + "/disable")), null, member), 403, "forbidden");
        assertThat(json(call(get(path("/automations")), null, member))).hasSize(1);

        assertError(call(post(path("/automations")), Map.of("name", "x", "trigger", "WHENEVER", "severity", "SEV1"),
                owner), 400, "invalid_request");
        assertError(call(post(path("/automations")), Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED"), owner), 400,
                "invalid_request");
        assertError(call(post(path("/automations")), Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED",
                "severity", "SEV1", "note", "wrong trigger's field"), owner), 400, "invalid_request");
        assertError(call(post(path("/automations")), Map.of("name", "x", "trigger", "INCIDENT_OPENED", "note", "n",
                "statuses", List.of("FAILED")), owner), 400, "invalid_request");
        assertError(call(post(path("/automations")), Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED",
                "severity", "SEV1", "statuses", List.of("DEPLOYING")), owner), 400, "invalid_request");
        String other = id(call(post("/projects"), Map.of("organizationId", org, "name", "Q", "key", "OTH"), owner));
        String foreignEnv = id(call(post("/projects/" + other + "/environments"), Map.of("name", "e", "tier",
                "STAGING"), owner));
        assertError(call(post(path("/automations")), Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED",
                "severity", "SEV1", "environmentId", foreignEnv), owner), 400, "invalid_request");
        String foreignAutomation = id(call(post("/projects/" + other + "/automations"), valid, owner));
        assertError(call(post(path("/automations/" + foreignAutomation + "/disable")), null, owner), 404,
                "automation_not_found");
    }

    @Test
    void theLimitCountsDisabledOnes() throws Exception {
        String first = automation(Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV3"));
        ok(call(post(path("/automations/" + first + "/disable")), null, owner));
        jdbc.update("INSERT INTO automations (id, organization_id, project_id, name, trigger_type, action_type, "
                + "action_severity, created_by) SELECT gen_random_uuid(), organization_id, project_id, 'bulk', "
                + "trigger_type, action_type, action_severity, created_by FROM automations, generate_series(1, ?) "
                + "WHERE id = ?::uuid", AutomationService.MAX_PER_PROJECT - 1, first);
        assertError(call(post(path("/automations")), Map.of("name", "y", "trigger", "DEPLOYMENT_FINISHED",
                "severity", "SEV3"), owner), 409, "automation_limit_reached");
    }

    // --- helpers

    private int incidentsOf(String automation) {
        return jdbc.queryForObject("SELECT count(*) FROM incidents WHERE automation_id = ?::uuid", Integer.class, automation);
    }

    private List<String> timelineKinds(String automation) {
        return jdbc.queryForList("SELECT kind FROM incident_timeline t JOIN incidents i ON i.id = t.incident_id "
                + "WHERE i.automation_id = ?::uuid ORDER BY occurred_at, t.id", String.class, automation);
    }

    private void deploy(String environment, String release) throws Exception {
        MockHttpServletResponse r = call(post(path("/environments/" + environment + "/deployments")),
                Map.of("release", release), owner);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(202);
        relay.drainAll();   // worker steps, then automations, then chained automations
    }

    private String automation(Map<String, Object> body) throws Exception {
        MockHttpServletResponse r = call(post(path("/automations")), new HashMap<>(body), owner);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return json(r).get("id").asString();
    }

    private String path(String suffix) {
        return "/projects/" + project + suffix;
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
