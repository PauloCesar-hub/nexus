package com.nexus.api.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ROADMAP 1.11. The attacker is a REAL member of a DIFFERENT real
 * organization (CLAUDE.md: tenant-escape tests use exactly that), holding
 * valid ids of the victim's resources "learned elsewhere".
 *
 * <p>Two properties for every resource and verb:
 * <ol>
 *   <li><b>Indistinguishable:</b> the response for "exists in another tenant"
 *       is byte-identical to the one for "does not exist" - status, headers,
 *       body - except the timestamp. Otherwise the 404 leaks existence.</li>
 *   <li><b>No side effect:</b> a rejected write left the database untouched.
 *       A 404 that still wrote would be the worst kind of bug.</li>
 * </ol>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class TenantIsolationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private Tenant alice;
    private Tenant bob;

    @BeforeEach
    void twoRealTenants() throws Exception {
        alice = tenant("alice");
        bob = tenant("bob");
    }

    @Test
    void controlBobCanUseHisOwnResources() throws Exception {
        // Guards against false positives: the 404s below must come from tenant
        // checks, not from a broken token or setup.
        assertThat(perform(get("/organizations/" + bob.orgId), bob).getStatus()).isEqualTo(200);
        assertThat(perform(get("/projects/" + bob.projectId), bob).getStatus()).isEqualTo(200);
        assertThat(perform(get("/issues/" + bob.issueId), bob).getStatus()).isEqualTo(200);
    }

    @Test
    void readingAnotherTenantsOrganizationLooksExactlyLikeANonexistentOne() throws Exception {
        assertIndistinguishable(
                get("/organizations/" + alice.orgId),
                get("/organizations/" + UUID.randomUUID()));
    }

    @Test
    void readingAnotherTenantsProjectLooksExactlyLikeANonexistentOne() throws Exception {
        assertIndistinguishable(
                get("/projects/" + alice.projectId),
                get("/projects/" + UUID.randomUUID()));
    }

    @Test
    void readingAnotherTenantsIssueLooksExactlyLikeANonexistentOne() throws Exception {
        assertIndistinguishable(
                get("/issues/" + alice.issueId),
                get("/issues/" + UUID.randomUUID()));
    }

    @Test
    void creatingAProjectInAnotherTenantsOrganizationIsRejectedAndWritesNothing() throws Exception {
        int before = count("SELECT count(*) FROM projects WHERE organization_id = ?", alice.orgId);

        assertIndistinguishable(
                json(post("/projects"), Map.of("organizationId", alice.orgId, "name", "Sneaky", "key", "SNEAK")),
                json(post("/projects"), Map.of("organizationId", UUID.randomUUID(), "name", "Sneaky", "key", "SNEAK")));

        assertThat(count("SELECT count(*) FROM projects WHERE organization_id = ?", alice.orgId)).isEqualTo(before);
    }

    @Test
    void creatingAnIssueInAnotherTenantsProjectIsRejectedAndWritesNothing() throws Exception {
        int before = count("SELECT count(*) FROM issues WHERE project_id = ?", alice.projectId);

        assertIndistinguishable(
                json(post("/issues"), Map.of("projectId", alice.projectId, "title", "Sneaky")),
                json(post("/issues"), Map.of("projectId", UUID.randomUUID(), "title", "Sneaky")));

        assertThat(count("SELECT count(*) FROM issues WHERE project_id = ?", alice.projectId)).isEqualTo(before);
    }

    @Test
    void changingAnotherTenantsIssueIsRejectedAndLeavesItUntouched() throws Exception {
        Map<String, Object> before = jdbc.queryForMap(
                "SELECT status, version, updated_at FROM issues WHERE id = ?", alice.issueId);

        // Bob even sends the CORRECT current version: the tenant check must come first.
        long version = ((Number) before.get("version")).longValue();
        assertIndistinguishable(
                json(patch("/issues/" + alice.issueId + "/status"), Map.of("status", "DONE", "expectedVersion", version)),
                json(patch("/issues/" + UUID.randomUUID() + "/status"), Map.of("status", "DONE", "expectedVersion", version)));

        assertThat(jdbc.queryForMap("SELECT status, version, updated_at FROM issues WHERE id = ?", alice.issueId))
                .isEqualTo(before);
    }

    /**
     * Found by mutation testing: with the tenant check moved after the UPDATE,
     * a correct version was still safe (the 404 rolls the transaction back), but
     * a WRONG version took the conflict path first and answered 409 with the
     * victim's currentVersion - leaking existence and state. Must be the same 404.
     */
    @Test
    void changingAnotherTenantsIssueWithAWrongVersionStillLooksLikeNotFound() throws Exception {
        assertIndistinguishable(
                json(patch("/issues/" + alice.issueId + "/status"), Map.of("status", "DONE", "expectedVersion", 999)),
                json(patch("/issues/" + UUID.randomUUID() + "/status"), Map.of("status", "DONE", "expectedVersion", 999)));
    }

    @Test
    void archivingAnotherTenantsProjectIsRejectedAndPreservesItsState() throws Exception {
        Map<String, Object> before = jdbc.queryForMap(
                "SELECT archived_at, version FROM projects WHERE id = ?", alice.projectId);

        assertIndistinguishable(post("/projects/" + alice.projectId + "/archive"),
                post("/projects/" + UUID.randomUUID() + "/archive"));

        assertThat(jdbc.queryForMap("SELECT archived_at, version FROM projects WHERE id = ?", alice.projectId))
                .isEqualTo(before);
    }

    // --- environments (ROADMAP 8.1, ADR-038)

    @Test
    void readingAnotherTenantsEnvironmentsLooksExactlyLikeANonexistentProject() throws Exception {
        assertIndistinguishable(
                get("/projects/" + alice.projectId + "/environments/" + alice.environmentId),
                get("/projects/" + UUID.randomUUID() + "/environments/" + UUID.randomUUID()));
        assertIndistinguishable(
                get("/projects/" + alice.projectId + "/environments"),
                get("/projects/" + UUID.randomUUID() + "/environments"));
    }

    /** Bob's OWN project in the path, Alice's environment id: must look like any unknown environment. */
    @Test
    void anotherTenantsEnvironmentIdUnderMyOwnProjectIsJustNotFound() throws Exception {
        MockHttpServletResponse foreign = perform(
                get("/projects/" + bob.projectId + "/environments/" + alice.environmentId), bob);
        MockHttpServletResponse unknown = perform(
                get("/projects/" + bob.projectId + "/environments/" + UUID.randomUUID()), bob);
        assertThat(foreign.getStatus()).isEqualTo(404).isEqualTo(unknown.getStatus());
        assertThat(withoutTimestamp(foreign.getContentAsString()))
                .isEqualTo(withoutTimestamp(unknown.getContentAsString()));
    }

    @Test
    void creatingAnEnvironmentInAnotherTenantsProjectIsRejectedAndWritesNothing() throws Exception {
        int before = count("SELECT count(*) FROM environments WHERE project_id = ?", alice.projectId);

        assertIndistinguishable(
                json(post("/projects/" + alice.projectId + "/environments"), Map.of("name", "sneaky", "tier", "STAGING")),
                json(post("/projects/" + UUID.randomUUID() + "/environments"), Map.of("name", "sneaky", "tier", "STAGING")));

        assertThat(count("SELECT count(*) FROM environments WHERE project_id = ?", alice.projectId)).isEqualTo(before);
    }

    /** Right AND wrong versions, and archive/restore: no check may run before the tenant check. */
    @Test
    void changingAnotherTenantsEnvironmentIsRejectedAndLeavesItUntouched() throws Exception {
        String sql = "SELECT name, tier, archived_at, version, updated_at FROM environments WHERE id = ?";
        Map<String, Object> before = jdbc.queryForMap(sql, alice.environmentId);
        long version = ((Number) before.get("version")).longValue();
        String path = "/projects/" + alice.projectId + "/environments/" + alice.environmentId;
        String nowhere = "/projects/" + UUID.randomUUID() + "/environments/" + UUID.randomUUID();

        for (long v : new long[] {version, 999}) {
            assertIndistinguishable(
                    json(patch(path), Map.of("tier", "DEVELOPMENT", "expectedVersion", v)),
                    json(patch(nowhere), Map.of("tier", "DEVELOPMENT", "expectedVersion", v)));
        }
        assertIndistinguishable(post(path + "/archive"), post(nowhere + "/archive"));
        assertIndistinguishable(post(path + "/restore"), post(nowhere + "/restore"));

        assertThat(jdbc.queryForMap(sql, alice.environmentId)).isEqualTo(before);
    }

    // --- deployments (ROADMAP 8.2, ADR-039)

    @Test
    void readingAnotherTenantsDeploymentsLooksExactlyLikeANonexistentProject() throws Exception {
        String deployment = aliceDeployment();
        assertIndistinguishable(
                get("/projects/" + alice.projectId + "/deployments/" + deployment),
                get("/projects/" + UUID.randomUUID() + "/deployments/" + UUID.randomUUID()));
        assertIndistinguishable(
                get("/projects/" + alice.projectId + "/environments/" + alice.environmentId + "/deployments"),
                get("/projects/" + UUID.randomUUID() + "/environments/" + UUID.randomUUID() + "/deployments"));
    }

    @Test
    void deployingToAnotherTenantsEnvironmentIsRejectedAndWritesNothing() throws Exception {
        int before = count("SELECT count(*) FROM deployments WHERE environment_id = ?", alice.environmentId);
        assertIndistinguishable(
                json(post("/projects/" + alice.projectId + "/environments/" + alice.environmentId + "/deployments"),
                        Map.of("release", "1.0.0")),
                json(post("/projects/" + UUID.randomUUID() + "/environments/" + UUID.randomUUID() + "/deployments"),
                        Map.of("release", "1.0.0")));
        assertThat(count("SELECT count(*) FROM deployments WHERE environment_id = ?", alice.environmentId))
                .isEqualTo(before);
    }

    @Test
    void cancellingAnotherTenantsDeploymentIsRejectedAndLeavesItRunning() throws Exception {
        String deployment = aliceDeployment();
        String sql = "SELECT status, version, updated_at FROM deployments WHERE id = ?::uuid";
        Map<String, Object> before = jdbc.queryForMap(sql, deployment);
        assertIndistinguishable(
                post("/projects/" + alice.projectId + "/deployments/" + deployment + "/cancel"),
                post("/projects/" + UUID.randomUUID() + "/deployments/" + UUID.randomUUID() + "/cancel"));
        assertThat(jdbc.queryForMap(sql, deployment)).isEqualTo(before);
    }

    /** A QUEUED deployment of Alice's (the relay is off in tests: it stays queued). */
    private String aliceDeployment() throws Exception {
        MockHttpServletResponse accepted = perform(json(post("/projects/" + alice.projectId + "/environments/"
                + alice.environmentId + "/deployments"), Map.of("release", "1.0.0")), alice);
        assertThat(accepted.getStatus()).as(accepted.getContentAsString()).isEqualTo(202);
        return objectMapper.readTree(accepted.getContentAsString()).get("id").asString();
    }

    // --- incidents (ROADMAP 8.3, ADR-040)

    @Test
    void readingAnotherTenantsIncidentsLooksExactlyLikeANonexistentProject() throws Exception {
        String incident = aliceIncident();
        String nowhere = "/projects/" + UUID.randomUUID() + "/incidents";
        String alices = "/projects/" + alice.projectId + "/incidents";
        assertIndistinguishable(get(alices + "/" + incident), get(nowhere + "/" + UUID.randomUUID()));
        assertIndistinguishable(get(alices + "/" + incident + "/timeline"),
                get(nowhere + "/" + UUID.randomUUID() + "/timeline"));
        assertIndistinguishable(get(alices), get(nowhere));
        assertIndistinguishable(get("/projects/" + alice.projectId + "/alert-rules"),
                get("/projects/" + UUID.randomUUID() + "/alert-rules"));
    }

    @Test
    void openingRulingOrSamplingIntoAnotherTenantsProjectIsRejectedAndWritesNothing() throws Exception {
        int incidentsBefore = count("SELECT count(*) FROM incidents WHERE project_id = ?", alice.projectId);
        int rulesBefore = count("SELECT count(*) FROM alert_rules WHERE project_id = ?", alice.projectId);
        String alices = "/projects/" + alice.projectId;
        String nowhere = "/projects/" + UUID.randomUUID();
        assertIndistinguishable(json(post(alices + "/incidents"), Map.of("title", "sneaky")),
                json(post(nowhere + "/incidents"), Map.of("title", "sneaky")));
        Map<String, Object> rule = Map.of("metric", "m", "comparator", "GT", "threshold", 0, "severity", "SEV1");
        assertIndistinguishable(json(post(alices + "/alert-rules"), rule), json(post(nowhere + "/alert-rules"), rule));
        assertIndistinguishable(json(post(alices + "/metric-samples"), Map.of("metric", "m", "value", 1)),
                json(post(nowhere + "/metric-samples"), Map.of("metric", "m", "value", 1)));
        assertThat(count("SELECT count(*) FROM incidents WHERE project_id = ?", alice.projectId))
                .isEqualTo(incidentsBefore);
        assertThat(count("SELECT count(*) FROM alert_rules WHERE project_id = ?", alice.projectId))
                .isEqualTo(rulesBefore);
    }

    /** Right AND wrong versions, and notes: no check may run before the tenant check. */
    @Test
    void changingAnotherTenantsIncidentIsRejectedAndLeavesItUntouched() throws Exception {
        String incident = aliceIncident();
        String sql = "SELECT status, version, updated_at, (SELECT count(*) FROM incident_timeline t "
                + "WHERE t.incident_id = i.id) AS lines FROM incidents i WHERE id = ?::uuid";
        Map<String, Object> before = jdbc.queryForMap(sql, incident);
        String path = "/projects/" + alice.projectId + "/incidents/" + incident;
        String nowhere = "/projects/" + UUID.randomUUID() + "/incidents/" + UUID.randomUUID();
        for (long v : new long[] {0, 999}) {
            assertIndistinguishable(json(post(path + "/status"), Map.of("status", "ACKNOWLEDGED", "expectedVersion", v)),
                    json(post(nowhere + "/status"), Map.of("status", "ACKNOWLEDGED", "expectedVersion", v)));
        }
        assertIndistinguishable(json(post(path + "/notes"), Map.of("text", "sneaky")),
                json(post(nowhere + "/notes"), Map.of("text", "sneaky")));
        assertThat(jdbc.queryForMap(sql, incident)).isEqualTo(before);
    }

    private String aliceIncident() throws Exception {
        MockHttpServletResponse opened = perform(json(post("/projects/" + alice.projectId + "/incidents"),
                Map.of("title", "alice's outage")), alice);
        assertThat(opened.getStatus()).as(opened.getContentAsString()).isEqualTo(201);
        return objectMapper.readTree(opened.getContentAsString()).get("id").asString();
    }

    // --- teams (ROADMAP 8.4, ADR-041)

    @Test
    void readingAnotherTenantsTeamsLooksExactlyLikeANonexistentOrganization() throws Exception {
        String team = aliceTeam();
        String alices = "/organizations/" + alice.orgId + "/teams";
        String nowhere = "/organizations/" + UUID.randomUUID() + "/teams";
        assertIndistinguishable(get(alices), get(nowhere));
        assertIndistinguishable(get(alices + "/" + team), get(nowhere + "/" + UUID.randomUUID()));
        assertIndistinguishable(get(alices + "/" + team + "/members"), get(nowhere + "/" + UUID.randomUUID() + "/members"));
    }

    /** Right AND wrong versions; membership with Bob's own id (he is NOT in Alice's organization). */
    @Test
    void changingAnotherTenantsTeamsIsRejectedAndLeavesThemUntouched() throws Exception {
        String team = aliceTeam();
        UUID bobId = jdbc.queryForObject("SELECT user_id FROM organization_members WHERE organization_id = ?",
                UUID.class, bob.orgId);
        String sql = "SELECT name, version, archived_at, (SELECT count(*) FROM team_members m WHERE m.team_id = t.id) "
                + "AS members FROM teams t WHERE id = ?::uuid";
        int teamsBefore = count("SELECT count(*) FROM teams WHERE organization_id = ?", alice.orgId);
        Map<String, Object> before = jdbc.queryForMap(sql, team);
        String path = "/organizations/" + alice.orgId + "/teams/" + team;
        String nowhere = "/organizations/" + UUID.randomUUID() + "/teams/" + UUID.randomUUID();

        assertIndistinguishable(json(post("/organizations/" + alice.orgId + "/teams"), Map.of("name", "x", "slug", "x")),
                json(post("/organizations/" + UUID.randomUUID() + "/teams"), Map.of("name", "x", "slug", "x")));
        for (long v : new long[] {0, 999}) {
            assertIndistinguishable(json(patch(path), Map.of("name", "pwned", "expectedVersion", v)),
                    json(patch(nowhere), Map.of("name", "pwned", "expectedVersion", v)));
        }
        assertIndistinguishable(post(path + "/archive"), post(nowhere + "/archive"));
        assertIndistinguishable(put(path + "/members/" + bobId), put(nowhere + "/members/" + bobId));
        assertIndistinguishable(delete(path + "/members/" + bobId), delete(nowhere + "/members/" + bobId));

        assertThat(jdbc.queryForMap(sql, team)).isEqualTo(before);
        assertThat(count("SELECT count(*) FROM teams WHERE organization_id = ?", alice.orgId)).isEqualTo(teamsBefore);
    }

    /**
     * Bob's OWN organization in the path, Alice's team id (found by mutation testing: with the
     * team not scoped to the path's organization, every other test still passed - they all put
     * Alice's organization in the path, which fails first). Must look like any unknown team, for
     * reads AND writes, and leave Alice's team untouched.
     */
    @Test
    void anotherTenantsTeamIdUnderMyOwnOrganizationIsJustNotFound() throws Exception {
        String team = aliceTeam();
        UUID bobId = jdbc.queryForObject("SELECT user_id FROM organization_members WHERE organization_id = ?",
                UUID.class, bob.orgId);
        String sql = "SELECT name, version, archived_at, (SELECT count(*) FROM team_members m WHERE m.team_id = t.id) "
                + "AS members FROM teams t WHERE id = ?::uuid";
        Map<String, Object> before = jdbc.queryForMap(sql, team);
        String foreign = "/organizations/" + bob.orgId + "/teams/" + team;
        String unknown = "/organizations/" + bob.orgId + "/teams/" + UUID.randomUUID();
        for (MockHttpServletRequestBuilder[] pair : new MockHttpServletRequestBuilder[][] {
                {get(foreign), get(unknown)},
                {get(foreign + "/members"), get(unknown + "/members")},
                {json(patch(foreign), Map.of("name", "pwned", "expectedVersion", 0)),
                        json(patch(unknown), Map.of("name", "pwned", "expectedVersion", 0))},
                {post(foreign + "/archive"), post(unknown + "/archive")},
                {put(foreign + "/members/" + bobId), put(unknown + "/members/" + bobId)}}) {
            MockHttpServletResponse a = perform(pair[0], bob);
            MockHttpServletResponse b = perform(pair[1], bob);
            assertThat(a.getStatus()).isEqualTo(404).isEqualTo(b.getStatus());
            assertThat(withoutTimestamp(a.getContentAsString())).isEqualTo(withoutTimestamp(b.getContentAsString()));
        }
        assertThat(jdbc.queryForMap(sql, team)).isEqualTo(before);
    }

    /** Bob's OWN organization and team; Alice (not a member of Bob's organization) cannot be added. */
    @Test
    void aPersonFromAnotherOrganizationCannotBeAddedToMyTeam() throws Exception {
        MockHttpServletResponse created = perform(json(post("/organizations/" + bob.orgId + "/teams"),
                Map.of("name", "bobs", "slug", "bobs")), bob);
        String team = objectMapper.readTree(created.getContentAsString()).get("id").asString();
        UUID aliceId = jdbc.queryForObject("SELECT user_id FROM organization_members WHERE organization_id = ?",
                UUID.class, alice.orgId);
        MockHttpServletResponse added = perform(put("/organizations/" + bob.orgId + "/teams/" + team + "/members/"
                + aliceId), bob);
        assertThat(added.getStatus()).isEqualTo(400);
        assertThat(count("SELECT count(*) FROM team_members WHERE user_id = ?", aliceId)).isZero();
    }

    private String aliceTeam() throws Exception {
        MockHttpServletResponse created = perform(json(post("/organizations/" + alice.orgId + "/teams"),
                Map.of("name", "alice's team", "slug", "core")), alice);
        assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
        String team = objectMapper.readTree(created.getContentAsString()).get("id").asString();
        UUID aliceId = jdbc.queryForObject("SELECT user_id FROM organization_members WHERE organization_id = ?",
                UUID.class, alice.orgId);
        assertThat(perform(put("/organizations/" + alice.orgId + "/teams/" + team + "/members/" + aliceId), alice)
                .getStatus()).isEqualTo(201);
        return team;
    }

    // --- automations (ROADMAP 8.5, ADR-042)

    @Test
    void readingAndChangingAnotherTenantsAutomationsIsRejectedAndLeavesThemUntouched() throws Exception {
        String automation = aliceAutomation();
        String alices = "/projects/" + alice.projectId + "/automations";
        String nowhere = "/projects/" + UUID.randomUUID() + "/automations";
        String sql = "SELECT enabled, version FROM automations WHERE id = ?::uuid";
        Map<String, Object> before = jdbc.queryForMap(sql, automation);
        int count = count("SELECT count(*) FROM automations WHERE project_id = ?", alice.projectId);

        assertIndistinguishable(get(alices), get(nowhere));
        assertIndistinguishable(get(alices + "/" + automation + "/runs"), get(nowhere + "/" + UUID.randomUUID() + "/runs"));
        Map<String, Object> body = Map.of("name", "x", "trigger", "DEPLOYMENT_FINISHED", "severity", "SEV1");
        assertIndistinguishable(json(post(alices), body), json(post(nowhere), body));
        assertIndistinguishable(post(alices + "/" + automation + "/disable"),
                post(nowhere + "/" + UUID.randomUUID() + "/disable"));

        assertThat(jdbc.queryForMap(sql, automation)).isEqualTo(before);
        assertThat(count("SELECT count(*) FROM automations WHERE project_id = ?", alice.projectId)).isEqualTo(count);
    }

    /** Both shapes (CLAUDE.md): Bob's OWN project in the path, Alice's automation id. */
    @Test
    void anotherTenantsAutomationIdUnderMyOwnProjectIsJustNotFound() throws Exception {
        String automation = aliceAutomation();
        String sql = "SELECT enabled, version FROM automations WHERE id = ?::uuid";
        Map<String, Object> before = jdbc.queryForMap(sql, automation);
        String foreign = "/projects/" + bob.projectId + "/automations/" + automation;
        String unknown = "/projects/" + bob.projectId + "/automations/" + UUID.randomUUID();
        for (String action : new String[] {"/disable", "/enable", "/runs"}) {
            MockHttpServletRequestBuilder a = action.equals("/runs") ? get(foreign + action) : post(foreign + action);
            MockHttpServletRequestBuilder b = action.equals("/runs") ? get(unknown + action) : post(unknown + action);
            MockHttpServletResponse ra = perform(a, bob);
            MockHttpServletResponse rb = perform(b, bob);
            assertThat(ra.getStatus()).as(action).isEqualTo(404).isEqualTo(rb.getStatus());
            assertThat(withoutTimestamp(ra.getContentAsString())).isEqualTo(withoutTimestamp(rb.getContentAsString()));
        }
        assertThat(jdbc.queryForMap(sql, automation)).isEqualTo(before);
    }

    private String aliceAutomation() throws Exception {
        MockHttpServletResponse created = perform(json(post("/projects/" + alice.projectId + "/automations"),
                Map.of("name", "alice's", "trigger", "INCIDENT_OPENED", "note", "runbook")), alice);
        assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
        return objectMapper.readTree(created.getContentAsString()).get("id").asString();
    }

    // --- helpers

    /** Same status, same header names and values, same body - ignoring only the timestamp. */
    private void assertIndistinguishable(MockHttpServletRequestBuilder otherTenants,
                                         MockHttpServletRequestBuilder nonexistent) throws Exception {
        MockHttpServletResponse a = perform(otherTenants, bob);
        MockHttpServletResponse b = perform(nonexistent, bob);

        assertThat(a.getStatus()).as("status").isEqualTo(404).isEqualTo(b.getStatus());
        assertThat(new TreeSet<>(a.getHeaderNames())).as("header names").isEqualTo(new TreeSet<>(b.getHeaderNames()));
        for (String header : a.getHeaderNames()) {
            assertThat(a.getHeaders(header)).as("header %s", header).isEqualTo(b.getHeaders(header));
        }
        assertThat(withoutTimestamp(a.getContentAsString())).as("body")
                .isEqualTo(withoutTimestamp(b.getContentAsString()));
    }

    private String withoutTimestamp(String body) throws Exception {
        JsonNode node = objectMapper.readTree(body);
        ((ObjectNode) node).remove("timestamp");
        return objectMapper.writeValueAsString(node);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, Tenant as) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, as.bearer)).andReturn().getResponse();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
    }

    private int count(String sql, UUID id) {
        return jdbc.queryForObject(sql, Integer.class, id);
    }

    private Tenant tenant(String name) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String email = name + "-" + suffix + "@example.com";
        mockMvc.perform(json(post("/auth/register"),
                Map.of("email", email, "password", "s3cret1234", "displayName", name)));
        String login = mockMvc.perform(json(post("/auth/login"), Map.of("email", email, "password", "s3cret1234")))
                .andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + objectMapper.readTree(login).get("accessToken").asString();
        Tenant t = new Tenant(bearer);
        t.orgId = id(json(post("/organizations"), Map.of("name", name, "slug", name + "-" + suffix)), bearer);
        t.projectId = id(json(post("/projects"), Map.of("organizationId", t.orgId, "name", name, "key", "PRJ")), bearer);
        t.issueId = id(json(post("/issues"), Map.of("projectId", t.projectId, "title", name + " issue")), bearer);
        t.environmentId = id(json(post("/projects/" + t.projectId + "/environments"),
                Map.of("name", "production", "tier", "PRODUCTION")), bearer);
        return t;
    }

    private UUID id(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        MockHttpServletResponse response =
                mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).as("setup: %s", response.getContentAsString()).isEqualTo(201);
        return UUID.fromString(objectMapper.readTree(response.getContentAsString()).get("id").asString());
    }

    private static final class Tenant {
        private final String bearer;
        private UUID orgId;
        private UUID projectId;
        private UUID issueId;
        private UUID environmentId;

        private Tenant(String bearer) {
            this.bearer = bearer;
        }
    }
}
