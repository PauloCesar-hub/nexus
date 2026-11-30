package com.nexus.api.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.project.application.query.VisibleProjectsQuery;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * ADR-069: the three organization overviews cover exactly the projects the caller can see. A total
 * is a leak too: it must not count one row that the caller could not open.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class OverviewIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final List<String> OVERVIEWS = List.of("issue-overview", "incident-overview", "deployment-overview");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    private User owner;
    private User member;
    private String org;
    private String open;
    private String secret;

    @BeforeEach
    void anOrganizationWithAnOpenAndAPrivateProject() throws Exception {
        owner = user();
        member = user();
        org = organization(owner);
        ok(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner);
        open = filledProject(org, "OPN", "ORGANIZATION", owner);
        secret = filledProject(org, "SEC", "PRIVATE", owner);
    }

    @Test
    void aMemberSeesNothingOfAPrivateProjectUntilAddedToItAndNothingAfterLeavingIt() throws Exception {
        assertCovers(member, "OPN");
        assertCovers(owner, "OPN", "SEC");   // project.manage sees every project

        ok(post("/projects/" + secret + "/members"), Map.of("email", member.email), owner);
        assertCovers(member, "OPN", "SEC");

        ok(delete("/projects/" + secret + "/members/" + member.id), null, owner);
        assertCovers(member, "OPN");
    }

    @Test
    void makingAProjectPrivateRemovesItAtOnce() throws Exception {
        assertCovers(member, "OPN");
        ok(patch("/projects/" + open + "/visibility"), Map.of("visibility", "PRIVATE"), owner);
        assertCovers(member);
    }

    @Test
    void demotingAnAdminRemovesThePrivateProjects() throws Exception {
        String role = "/organizations/" + org + "/members/" + member.id;
        ok(patch(role), Map.of("role", "ADMIN"), owner);
        assertCovers(member, "OPN", "SEC");
        ok(patch(role), Map.of("role", "MEMBER"), owner);
        assertCovers(member, "OPN");
    }

    @Test
    void anotherOrganizationOfTheSameCallerIsNeverMixedIn() throws Exception {
        String other = organization(member);
        filledProject(other, "OTH", "ORGANIZATION", member);
        String issue = issue(open, "assigned here", member);
        assign(issue, member, member);

        assertCoversIn(other, member, "OTH");
        JsonNode here = overview("issue-overview", org, member);
        assertThat(keys(here.get("assignedToMe"))).containsExactly("OPN-2");
        assertThat(here.get("assignedTotal").asLong()).isEqualTo(1);
        assertThat(overview("issue-overview", other, member).get("assignedTotal").asLong()).isZero();
    }

    @Test
    void anOutsiderGetsTheSameAnswerAsForAnOrganizationThatDoesNotExist() throws Exception {
        User outsider = user();
        filledProject(organization(outsider), "OUT", "ORGANIZATION", outsider);   // a real tenant of their own
        for (String path : OVERVIEWS) {
            MockHttpServletResponse theirs = call(get("/organizations/" + org + "/" + path), null, outsider);
            MockHttpServletResponse nowhere = call(get("/organizations/" + UUID.randomUUID() + "/" + path), null, outsider);
            assertThat(theirs.getStatus()).as(path).isEqualTo(404);
            assertThat(withoutTimestamp(theirs)).as(path).isEqualTo(withoutTimestamp(nowhere));
            assertThat(mockMvc.perform(get("/organizations/" + org + "/" + path)).andReturn().getResponse().getStatus())
                    .as("without a token: " + path).isEqualTo(401);
        }
    }

    @Test
    void aFormerMemberGets404() throws Exception {
        ok(delete("/organizations/" + org + "/members/" + member.id), null, owner);
        for (String path : OVERVIEWS) {
            assertThat(call(get("/organizations/" + org + "/" + path), null, member).getStatus()).as(path).isEqualTo(404);
        }
    }

    @Test
    void archivedProjectsAndTrashedIssuesAreLeftOut() throws Exception {
        String trashed = issue(open, "to the trash", owner);
        assign(trashed, member, owner);
        assertThat(overview("issue-overview", org, member).get("assignedTotal").asLong()).isEqualTo(1);
        ok(delete("/issues/" + trashed + "?expectedVersion=1"), null, owner);
        JsonNode issues = overview("issue-overview", org, member);
        assertThat(issues.get("assignedTotal").asLong()).isZero();
        assertCovers(member, "OPN");   // back to the project's one issue

        ok(post("/projects/" + open + "/archive"), null, owner);
        assertCovers(member);
    }

    /** The unassignment after losing access is asynchronous (ADR-015): the filter must not depend on it. */
    @Test
    void anIssueStillAssignedInAProjectTheCallerLostIsNotShown() throws Exception {
        ok(post("/projects/" + secret + "/members"), Map.of("email", member.email), owner);
        String issue = issue(secret, "secret work", owner);
        assign(issue, member, owner);
        assertThat(keys(overview("issue-overview", org, member).get("assignedToMe"))).containsExactly("SEC-2");

        ok(delete("/projects/" + secret + "/members/" + member.id), null, owner);

        assertThat(jdbc.queryForObject("SELECT assignee_id::text FROM issues WHERE id = ?::uuid", String.class, issue))
                .as("still assigned: the relay has not run").isEqualTo(member.id);
        JsonNode after = overview("issue-overview", org, member);
        assertThat(after.get("assignedTotal").asLong()).isZero();
        assertThat(after.get("assignedToMe")).isEmpty();
        assertThat(after.toString()).doesNotContain("secret work");
    }

    @Test
    void theIssueOverviewCountsEveryStatusAndListsOpenAssignedIssuesNewestFirst() throws Exception {
        List<String> created = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            created.add(issue(open, "mine " + i, owner));
            assign(created.get(i), member, owner);
        }
        status(created.get(0), "CANCELLED", 1);
        status(created.get(1), "IN_PROGRESS", 1);
        // Distinct, known times: created close together, they could otherwise tie.
        for (int i = 0; i < created.size(); i++) {
            jdbc.update("UPDATE issues SET updated_at = now() + ? * interval '1 second' WHERE id = ?::uuid", i, created.get(i));
        }

        JsonNode overview = overview("issue-overview", org, member);

        assertThat(overview.get("complete").asBoolean()).isTrue();
        assertThat(overview.get("countsByStatus").toString()).isEqualTo(
                "{\"BACKLOG\":11,\"TODO\":0,\"IN_PROGRESS\":1,\"IN_REVIEW\":0,\"DONE\":0,\"CANCELLED\":1}");
        assertThat(overview.get("assignedTotal").asLong()).as("the cancelled one is not open").isEqualTo(11);
        assertThat(titles(overview.get("assignedToMe"))).hasSize(10).startsWith("mine 11", "mine 10").doesNotContain("mine 0");
        assertThat(titles(overview.get("recentlyUpdated"))).hasSize(10).startsWith("mine 11", "mine 10");
        JsonNode first = overview.get("assignedToMe").get(0);
        assertThat(first.get("projectId").asString()).isEqualTo(open);
        assertThat(first.get("projectName").asString()).isEqualTo("Project OPN");
    }

    @Test
    void resolvedIncidentsAndArchivedEnvironmentsAreLeftOut() throws Exception {
        JsonNode incidents = overview("incident-overview", org, member);
        String incident = incidents.get("newest").get(0).get("id").asString();
        String status = "/projects/" + open + "/incidents/" + incident + "/status";
        ok(post(status), Map.of("status", "RESOLVED", "expectedVersion", 0), owner);
        assertThat(overview("incident-overview", org, member).get("unresolved").asLong()).isZero();
        assertThat(overview("incident-overview", org, member).get("newest")).isEmpty();

        JsonNode deployment = overview("deployment-overview", org, member).get("latest").get(0);
        assertThat(deployment.get("environmentName").asString()).isEqualTo("env-opn");
        jdbc.update("UPDATE environments SET archived_at = now() WHERE id = ?::uuid", deployment.get("environmentId").asString());
        assertThat(overview("deployment-overview", org, member).get("latest")).isEmpty();
    }

    @Test
    void anOrganizationWithoutVisibleProjectsIsEmptyNotAnError() throws Exception {
        User newcomer = user();
        assertCoversIn(organization(newcomer), newcomer);
    }

    @Test
    void moreProjectsThanTheLimitAreReportedAsIncomplete() throws Exception {
        bulkProjects(VisibleProjectsQuery.MAX_PROJECTS - 1);   // + the open one = exactly the limit
        for (String path : OVERVIEWS) {
            assertThat(overview(path, org, member).get("complete").asBoolean()).as(path).isTrue();
        }
        bulkProjects(1);
        for (String path : OVERVIEWS) {
            assertThat(overview(path, org, member).get("complete").asBoolean()).as(path).isFalse();
        }
    }

    // --- helpers

    private record User(String id, String email, String bearer) {
    }

    private void assertCovers(User caller, String... projectKeys) throws Exception {
        assertCoversIn(org, caller, projectKeys);
    }

    /** Every project of the fixture has one issue, one incident and one deployment. */
    private void assertCoversIn(String organization, User caller, String... projectKeys) throws Exception {
        List<String> projects = List.of(projectKeys);
        JsonNode issues = overview("issue-overview", organization, caller);
        long total = 0;
        for (JsonNode count : issues.get("countsByStatus")) {
            total += count.asLong();
        }
        long expected = jdbc.queryForObject("SELECT count(*) FROM issues i JOIN projects p ON p.id = i.project_id "
                + "WHERE p.organization_id = ?::uuid AND i.deleted_at IS NULL AND p.key = ANY (?)", Long.class,
                organization, projectKeys);
        assertThat(total).as("issue total").isEqualTo(expected).isGreaterThanOrEqualTo(projects.size());
        assertThat(keys(issues.get("recentlyUpdated")).stream().map(key -> key.split("-")[0]).distinct())
                .containsExactlyInAnyOrderElementsOf(projects);

        JsonNode incidents = overview("incident-overview", organization, caller);
        assertThat(incidents.get("unresolved").asLong()).as("incident total").isEqualTo(projects.size());
        assertThat(titles(incidents.get("newest"))).containsExactlyInAnyOrderElementsOf(
                projects.stream().map(key -> "Incident " + key).toList());

        JsonNode deployments = overview("deployment-overview", organization, caller);
        List<String> releases = new ArrayList<>();
        deployments.get("latest").forEach(deployment -> releases.add(deployment.get("release").asString()));
        assertThat(releases).containsExactlyInAnyOrderElementsOf(projects.stream().map(key -> "release-" + key).toList());
    }

    private String filledProject(String organization, String key, String visibility, User creator) throws Exception {
        String project = ok(post("/projects"), Map.of("organizationId", organization, "name", "Project " + key,
                "key", key, "visibility", visibility), creator).get("id").asString();
        issue(project, "Issue " + key, creator);
        ok(post("/projects/" + project + "/incidents"), Map.of("title", "Incident " + key), creator);
        String environment = ok(post("/projects/" + project + "/environments"),
                Map.of("name", "env-" + key.toLowerCase(java.util.Locale.ROOT), "tier", "STAGING"), creator)
                .get("id").asString();
        ok(post("/projects/" + project + "/environments/" + environment + "/deployments"),
                Map.of("release", "release-" + key), creator);
        return project;
    }

    private void bulkProjects(int count) {
        jdbc.update("INSERT INTO projects (organization_id, name, key, visibility, created_at, updated_at) "
                + "SELECT ?::uuid, 'bulk', 'B' || (SELECT count(*) FROM projects WHERE organization_id = ?::uuid) + g, "
                + "'ORGANIZATION', now() - g * interval '1 minute', now() FROM generate_series(1, ?) g", org, org, count);
    }

    private String organization(User creator) throws Exception {
        return ok(post("/organizations"), Map.of("name", "O", "slug", "ov-" + suffix()), creator).get("id").asString();
    }

    private String issue(String project, String title, User creator) throws Exception {
        return ok(post("/issues"), Map.of("projectId", project, "title", title), creator).get("id").asString();
    }

    private void assign(String issue, User assignee, User caller) throws Exception {
        ok(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", assignee.id, "expectedVersion", 0), caller);
    }

    private void status(String issue, String status, long version) throws Exception {
        ok(patch("/issues/" + issue + "/status"), Map.of("status", status, "expectedVersion", version), owner);
    }

    private JsonNode overview(String path, String organization, User caller) throws Exception {
        return ok(get("/organizations/" + organization + "/" + path), null, caller);
    }

    private static List<String> keys(JsonNode items) {
        return items.findValuesAsString("key");
    }

    private static List<String> titles(JsonNode items) {
        return items.findValuesAsString("title");
    }

    private String withoutTimestamp(MockHttpServletResponse response) throws Exception {
        ObjectNode body = (ObjectNode) json.readTree(response.getContentAsString());
        body.remove("timestamp");
        return body.toString();
    }

    private User user() throws Exception {
        String email = "ov-" + suffix() + "@example.com";
        Map<String, Object> body = new HashMap<>(Map.of("email", email, "password", "s3cret1234", "displayName", "U"));
        String id = ok(post("/auth/register"), body, null).get("id").asString();
        body.remove("displayName");
        return new User(id, email, ok(post("/auth/login"), body, null).get("accessToken").asString());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 12);
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, Object body, User caller) throws Exception {
        MockHttpServletResponse response = call(request, body, caller);
        assertThat(response.getStatus()).as(response.getContentAsString()).isBetween(200, 299);
        return response.getContentAsString().isEmpty() ? null : json.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, User caller) throws Exception {
        if (caller != null) {
            request.header("Authorization", "Bearer " + caller.bearer);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }
}
