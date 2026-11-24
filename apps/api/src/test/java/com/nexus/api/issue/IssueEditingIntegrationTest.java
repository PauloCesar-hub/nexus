package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.HashMap;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.4 / ADR-015: workflow, edits, assignment and assignee reconciliation. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class IssueEditingIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private com.nexus.api.shared.infrastructure.outbox.OutboxRelay outboxRelay;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private User owner;
    private User member;
    private UUID org;

    @BeforeEach
    void setUp() throws Exception {
        owner = user("owner");
        org = id(call(post("/organizations"), Map.of("name", "E", "slug", "e-" + suffix()), owner));
        member = user("member");
        status(call(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner), 201);
    }

    // --- workflow

    @Test
    void forbiddenTransitionTellsWhereTheIssueCanGo() throws Exception {
        UUID issue = issue(project("WF1", "ORGANIZATION"));

        MockHttpServletResponse r = changeStatus(issue, "DONE", 0, owner);

        assertThat(r.getStatus()).isEqualTo(409);
        JsonNode body = json(r);
        assertThat(body.get("error").asString()).isEqualTo("invalid_transition");
        assertThat(body.get("currentStatus").asString()).isEqualTo("BACKLOG");
        assertThat(texts(body.get("allowed"))).containsExactly("TODO", "IN_PROGRESS", "CANCELLED");
        assertThat(version(issue)).isZero();   // nothing written
    }

    @Test
    void fullLifecycleIncludingReviewReopenCancelAndRestore() throws Exception {
        UUID issue = issue(project("WF2", "ORGANIZATION"));
        long v = 0;
        for (String next : List.of("TODO", "IN_PROGRESS", "IN_REVIEW", "IN_PROGRESS", "IN_REVIEW", "DONE", "TODO",
                "CANCELLED", "BACKLOG")) {
            status(changeStatus(issue, next, v, owner), 200);
            v++;
        }
        assertThat(get(issue).get("status").asString()).isEqualTo("BACKLOG");
        assertThat(version(issue)).isEqualTo(9);
    }

    // --- details

    @Test
    void partialEditsBumpTheVersionAndANoOpDoesNot() throws Exception {
        UUID issue = issue(project("ED1", "ORGANIZATION"));

        JsonNode afterTitle = json(edit(issue, map("title", "Renamed", "expectedVersion", 0), member));
        assertThat(afterTitle.get("title").asString()).isEqualTo("Renamed");
        assertThat(afterTitle.get("version").asLong()).isEqualTo(1);

        JsonNode afterMore = json(edit(issue, map("description", "Some text", "priority", "high", "expectedVersion", 1), member));
        assertThat(afterMore.get("priority").asString()).isEqualTo("HIGH");
        assertThat(afterMore.get("title").asString()).isEqualTo("Renamed");   // untouched field kept

        JsonNode cleared = json(edit(issue, map("description", "", "expectedVersion", 2), member));
        assertThat(cleared.get("description").isNull()).isTrue();

        JsonNode noOp = json(edit(issue, map("title", "Renamed", "expectedVersion", 3), member));
        assertThat(noOp.get("version").asLong()).isEqualTo(3);
    }

    @Test
    void editValidationAndStaleVersion() throws Exception {
        UUID issue = issue(project("ED2", "ORGANIZATION"));
        assertError(edit(issue, map("title", "   ", "expectedVersion", 0), owner), 400, "invalid_request");
        assertError(edit(issue, map("priority", "URGENT", "expectedVersion", 0), owner), 400, "invalid_request");
        status(edit(issue, map("title", "A", "expectedVersion", 0), owner), 200);

        MockHttpServletResponse stale = edit(issue, map("title", "B", "expectedVersion", 0), member);
        assertError(stale, 409, "version_conflict");
        assertThat(json(stale).get("currentVersion").asLong()).isEqualTo(1);
        assertThat(get(issue).get("title").asString()).isEqualTo("A");
    }

    // --- assignment

    @Test
    void assigneeMustBeAbleToSeeTheProject() throws Exception {
        UUID secret = project("AS1", "PRIVATE");
        UUID issue = issue(secret);

        // member is in the organization but NOT in this private project
        assertError(assign(issue, member.id, 0, owner), 400, "invalid_assignee");

        status(call(post("/projects/" + secret + "/members"), Map.of("email", member.email), owner), 201);
        JsonNode assigned = json(assign(issue, member.id, 0, owner));
        assertThat(assigned.get("assigneeId").asString()).isEqualTo(member.id.toString());

        JsonNode unassigned = json(assign(issue, null, 1, owner));
        assertThat(unassigned.get("assigneeId").isNull()).isTrue();
    }

    // --- reconciliation (ADR-015): never assigned to someone who cannot see the project

    @Test
    void removedFromAPrivateProjectUnassignsAndBumpsTheVersion() throws Exception {
        UUID secret = project("RC1", "PRIVATE");
        status(call(post("/projects/" + secret + "/members"), Map.of("email", member.email), owner), 201);
        UUID issue = issue(secret);
        status(assign(issue, member.id, 0, owner), 200);

        status(call(delete("/projects/" + secret + "/members/" + member.id), null, owner), 204);
        outboxRelay.drainAll();   // reconciliation is an outbox consumer (ADR-025)

        assertThat(assigneeInDb(issue)).isNull();
        assertThat(version(issue)).isEqualTo(2);   // a concurrent editor holding v1 now gets a conflict
    }

    @Test
    void projectTurningPrivateUnassignsNonMembers() throws Exception {
        UUID p = project("RC2", "ORGANIZATION");
        UUID issue = issue(p);
        status(assign(issue, member.id, 0, owner), 200);

        status(call(patch("/projects/" + p + "/visibility"), Map.of("visibility", "PRIVATE"), owner), 200);
        outboxRelay.drainAll();

        assertThat(assigneeInDb(issue)).isNull();
    }

    @Test
    void leavingTheOrganizationUnassigns() throws Exception {
        UUID issue = issue(project("RC3", "ORGANIZATION"));
        status(assign(issue, member.id, 0, owner), 200);

        status(call(delete("/organizations/" + org + "/members/" + member.id), null, member), 204);
        outboxRelay.drainAll();

        assertThat(assigneeInDb(issue)).isNull();
    }

    @Test
    void leavingAnOrganizationWideProjectKeepsTheAssignmentBecauseTheyStillSeeIt() throws Exception {
        UUID p = project("RC4", "ORGANIZATION");
        status(call(post("/projects/" + p + "/members"), Map.of("email", member.email), owner), 201);
        UUID issue = issue(p);
        status(assign(issue, member.id, 0, owner), 200);

        status(call(delete("/projects/" + p + "/members/" + member.id), null, member), 204);

        assertThat(assigneeInDb(issue)).isEqualTo(member.id);   // no false unassignment
    }

    // --- tenancy and schema

    @Test
    void anotherTenantCannotEditOrAssignAndNothingChanges() throws Exception {
        UUID issue = issue(project("TN1", "ORGANIZATION"));
        User stranger = user("stranger");
        id(call(post("/organizations"), Map.of("name", "S", "slug", "s-" + suffix()), stranger));
        Map<String, Object> before = jdbc.queryForMap("SELECT title, assignee_id, version FROM issues WHERE id = ?", issue);

        for (var pair : List.of(
                List.of(edit(issue, map("title", "X", "expectedVersion", 0), stranger),
                        edit(UUID.randomUUID(), map("title", "X", "expectedVersion", 0), stranger)),
                List.of(assign(issue, stranger.id, 0, stranger), assign(UUID.randomUUID(), stranger.id, 0, stranger)))) {
            assertThat(pair.get(0).getStatus()).isEqualTo(404);
            assertThat(withoutTimestamp(pair.get(0))).isEqualTo(withoutTimestamp(pair.get(1)));
        }
        assertThat(jdbc.queryForMap("SELECT title, assignee_id, version FROM issues WHERE id = ?", issue)).isEqualTo(before);
    }

    @Test
    void unusedIssueAssigneesTableIsGone() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_name = 'issue_assignees'",
                Integer.class)).isZero();
    }

    // --- helpers

    private record User(UUID id, String email, String bearer) {
    }

    private UUID project(String key, String visibility) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", org, "name", key, "key", key, "visibility", visibility),
                owner));
    }

    private UUID issue(UUID projectId) throws Exception {
        return id(call(post("/issues"), Map.of("projectId", projectId, "title", "Issue"), owner));
    }

    private MockHttpServletResponse changeStatus(UUID issue, String status, long version, User by) throws Exception {
        return call(patch("/issues/" + issue + "/status"), Map.of("status", status, "expectedVersion", version), by);
    }

    private MockHttpServletResponse edit(UUID issue, Map<String, Object> body, User by) throws Exception {
        return call(patch("/issues/" + issue), body, by);
    }

    private MockHttpServletResponse assign(UUID issue, UUID assignee, long version, User by) throws Exception {
        return call(put("/issues/" + issue + "/assignee"), map("assigneeId", assignee, "expectedVersion", version), by);
    }

    private JsonNode get(UUID issue) throws Exception {
        return json(call(MockMvcRequestBuilders.get("/issues/" + issue), null, owner));
    }

    private long version(UUID issue) {
        return jdbc.queryForObject("SELECT version FROM issues WHERE id = ?", Long.class, issue);
    }

    private UUID assigneeInDb(UUID issue) {
        return jdbc.queryForObject("SELECT assignee_id FROM issues WHERE id = ?", UUID.class, issue);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();   // allows null values (unassign)
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new java.util.ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }

    private void assertError(MockHttpServletResponse r, int status, String error) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        assertThat(json(r).get("error").asString()).isEqualTo(error);
    }

    private static void status(MockHttpServletResponse r, int expected) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(expected);
    }

    private User user(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        UUID id = id(call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", name),
                null));
        String token = json(call(post("/auth/login"), Map.of("email", email, "password", "s3cret1234"), null))
                .get("accessToken").asString();
        return new User(id, email, "Bearer " + token);
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, User as) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        if (as != null) {
            request.header(HttpHeaders.AUTHORIZATION, as.bearer);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private UUID id(MockHttpServletResponse response) throws Exception {
        status(response, 201);
        return UUID.fromString(json(response).get("id").asString());
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString());
    }

    private String withoutTimestamp(MockHttpServletResponse response) throws Exception {
        var node = (tools.jackson.databind.node.ObjectNode) json(response);
        node.remove("timestamp");
        return node.toString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
