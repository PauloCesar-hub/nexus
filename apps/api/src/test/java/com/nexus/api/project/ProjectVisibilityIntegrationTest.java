package com.nexus.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
import org.slf4j.LoggerFactory;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.3 / ADR-014: per-project visibility, end to end. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture")
class ProjectVisibilityIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private com.nexus.api.shared.infrastructure.outbox.OutboxRelay outboxRelay;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private User owner;
    private User admin;
    private User member;
    private UUID org;

    @BeforeEach
    void setUp() throws Exception {
        owner = user("owner");
        org = id(call(post("/organizations"), Map.of("name", "V", "slug", "v-" + suffix()), owner));
        admin = joinOrg("admin", "ADMIN");
        member = joinOrg("member", "MEMBER");
    }

    @Test
    void newProjectsArePrivateByDefault() throws Exception {
        JsonNode created = json(call(post("/projects"), Map.of("organizationId", org, "name", "D", "key", "DEF"), owner));
        assertThat(created.get("visibility").asString()).isEqualTo("PRIVATE");
    }

    @Test
    void privateProjectIsInvisibleToOtherOrgMembersButVisibleToProjectMembersOwnersAndAdmins() throws Exception {
        UUID secret = project("SEC", "PRIVATE");
        UUID issue = id(call(post("/issues"), Map.of("projectId", secret, "title", "hidden"), owner));

        // invisible: byte-identical to a nonexistent project, everywhere it shows up
        assertSame404(get("/projects/" + secret), get("/projects/" + UUID.randomUUID()), member);
        assertSame404(get("/projects/" + secret + "/issues"), get("/projects/" + UUID.randomUUID() + "/issues"), member);
        assertThat(call(get("/issues/" + issue), null, member).getStatus()).isEqualTo(404);
        assertThat(call(post("/issues"), Map.of("projectId", secret, "title", "x"), member).getStatus()).isEqualTo(404);
        assertThat(projectIdsListedFor(member)).doesNotContain(secret);

        // visible to OWNER and ADMIN (project.manage)
        assertThat(call(get("/projects/" + secret), null, admin).getStatus()).isEqualTo(200);
        assertThat(projectIdsListedFor(admin)).contains(secret);
        assertThat(projectIdsListedFor(owner)).contains(secret);

        // and to project members
        addToProject(owner, secret, member).andStatus(201);
        assertThat(call(get("/issues/" + issue), null, member).getStatus()).isEqualTo(200);
        assertThat(projectIdsListedFor(member)).contains(secret);
    }

    @Test
    void organizationWideProjectIsVisibleToEveryOrgMember() throws Exception {
        UUID open = project("OPN", "ORGANIZATION");
        assertThat(call(get("/projects/" + open), null, member).getStatus()).isEqualTo(200);
        assertThat(projectIdsListedFor(member)).contains(open);
    }

    @Test
    void makingAProjectPrivateRevokesNonMembersImmediately() throws Exception {
        UUID p = project("FLP", "ORGANIZATION");
        assertThat(call(get("/projects/" + p), null, member).getStatus()).isEqualTo(200);

        JsonNode changed = json(call(patch("/projects/" + p + "/visibility"), Map.of("visibility", "private"), admin));

        assertThat(changed.get("visibility").asString()).isEqualTo("PRIVATE");
        assertThat(call(get("/projects/" + p), null, member).getStatus()).isEqualTo(404);
    }

    @Test
    void onlyOwnersAndAdminsManageVisibilityAndMembership() throws Exception {
        UUID open = project("MNG", "ORGANIZATION");
        User other = joinOrg("other", "MEMBER");

        assertError(call(patch("/projects/" + open + "/visibility"), Map.of("visibility", "PRIVATE"), member), 403, "forbidden");
        assertError(addToProject(member, open, other).response, 403, "forbidden");
        addToProject(admin, open, other).andStatus(201);
        assertError(call(delete("/projects/" + open + "/members/" + other.id), null, member), 403, "forbidden");
        // a project member may leave by themselves
        assertThat(call(delete("/projects/" + open + "/members/" + other.id), null, other).getStatus()).isEqualTo(204);
    }

    @Test
    void membershipErrors() throws Exception {
        UUID p = project("ERR", "PRIVATE");
        User outsider = user("outsider");   // registered, but not in the organization

        assertError(addToProject(owner, p, outsider).response, 404, "user_not_found");
        addToProject(owner, p, member).andStatus(201);
        assertError(addToProject(owner, p, member).response, 409, "already_project_member");
        assertError(call(delete("/projects/" + p + "/members/" + outsider.id), null, owner), 404, "member_not_found");
        assertError(call(patch("/projects/" + p + "/visibility"), Map.of("visibility", "PUBLIC"), owner), 400, "invalid_request");
    }

    @Test
    void aLateDepartureCleanupKeepsAMembershipGrantedAfterTheRejoin() throws Exception {
        UUID before = project("LT1", "PRIVATE");
        UUID after = project("LT2", "PRIVATE");
        addToProject(owner, before, member).andStatus(201);
        assertThat(call(delete("/organizations/" + org + "/members/" + member.id), null, owner).getStatus()).isEqualTo(204);
        assertThat(call(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner)
                .getStatus()).isEqualTo(201);
        addToProject(owner, after, member).andStatus(201);   // granted AFTER the re-join, BEFORE delivery

        outboxRelay.drainAll();   // the departure event arrives late

        assertThat(call(get("/projects/" + before), null, member).getStatus())
                .as("membership from before the departure: removed").isEqualTo(404);
        assertThat(call(get("/projects/" + after), null, member).getStatus())
                .as("membership granted after the re-join: kept").isEqualTo(200);
    }

    @Test
    void leavingTheOrganizationRemovesProjectMembershipsSoRejoiningDoesNotRestoreAccess() throws Exception {
        UUID secret = project("RJN", "PRIVATE");
        addToProject(owner, secret, member).andStatus(201);
        assertThat(call(get("/projects/" + secret), null, member).getStatus()).isEqualTo(200);

        assertThat(call(delete("/organizations/" + org + "/members/" + member.id), null, owner).getStatus()).isEqualTo(204);
        assertThat(call(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner)
                .getStatus()).isEqualTo(201);
        assertThat(call(get("/projects/" + secret), null, member).getStatus())
                .as("access after rejoining while the relay is paused").isEqualTo(404);
        assertThat(json(call(get("/organizations/" + org + "/projects"), null, member))
                .get("items").findValuesAsString("id")).doesNotContain(secret.toString());
        addToProject(owner, secret, member).andStatus(201);
        outboxRelay.drainAll();
        assertThat(call(get("/projects/" + secret), null, member).getStatus())
                .as("new project membership survives delivery of the earlier departure").isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM project_members WHERE project_id = ? AND user_id = ?",
                Integer.class, secret, member.id)).isEqualTo(1);
    }

    @Test
    void visibilityFilteredListingUsesTheCompositeIndexWithoutASort() throws Exception {
        project("IDX", "PRIVATE");
        // Realistic volume + fresh statistics, otherwise uq_projects_org_key (also
        // starting with organization_id) and a Sort can win a coin flip on a tiny table.
        jdbc.update("INSERT INTO projects (organization_id, name, key, visibility, created_at, updated_at) "
                + "SELECT ?, 'bulk', 'B' || g, 'ORGANIZATION', now() - g * interval '1 minute', now() "
                + "FROM generate_series(1, 300) g", org);
        jdbc.execute("ANALYZE projects");
        jdbc.execute("ANALYZE project_members");
        SqlCapture.clear();
        call(get("/organizations/" + org + "/projects?limit=5"), null, member);
        String sql = SqlCapture.statements().stream()
                .filter(s -> s.contains("from projects") && s.contains("order by")).reduce((a, b) -> b).orElseThrow();
        assertThat(sql.chars().filter(c -> c == '?').count()).as(sql).isEqualTo(4);   // org, visibility, user, limit

        String plan = jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder out = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + sql)) {
                explain.setObject(1, org);
                explain.setString(2, "ORGANIZATION");
                explain.setObject(3, member.id);
                explain.setInt(4, 6);
                try (ResultSet rs = explain.executeQuery()) {
                    while (rs.next()) {
                        out.append(rs.getString(1)).append('\n');
                    }
                }
            } finally {
                try (Statement st = connection.createStatement()) {
                    st.execute("RESET enable_seqscan");
                }
            }
            return out.toString();
        });
        LoggerFactory.getLogger(getClass()).info("Visible-projects SQL:\n{}\nPlan:\n{}", sql, plan);
        assertThat(plan).as(plan).contains("idx_projects_org_created").doesNotContain("Sort");
    }

    // --- helpers

    private record User(UUID id, String email, String bearer) {
    }

    private record Result(MockHttpServletResponse response) {
        void andStatus(int expected) throws Exception {
            assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        }
    }

    private UUID project(String key, String visibility) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", org, "name", key, "key", key, "visibility", visibility),
                owner));
    }

    private Result addToProject(User by, UUID projectId, User who) throws Exception {
        return new Result(call(post("/projects/" + projectId + "/members"), Map.of("email", who.email), by));
    }

    private List<UUID> projectIdsListedFor(User u) throws Exception {
        List<UUID> ids = new ArrayList<>();
        json(call(get("/organizations/" + org + "/projects?limit=100"), null, u)).get("items")
                .forEach(item -> ids.add(UUID.fromString(item.get("id").asString())));
        return ids;
    }

    private User joinOrg(String name, String role) throws Exception {
        User u = user(name);
        assertThat(call(post("/organizations/" + org + "/members"), Map.of("email", u.email, "role", role), owner)
                .getStatus()).isEqualTo(201);
        return u;
    }

    private void assertSame404(MockHttpServletRequestBuilder hidden, MockHttpServletRequestBuilder missing, User as)
            throws Exception {
        MockHttpServletResponse a = call(hidden, null, as);
        MockHttpServletResponse b = call(missing, null, as);
        assertThat(a.getStatus()).isEqualTo(404);
        assertThat(withoutTimestamp(a)).isEqualTo(withoutTimestamp(b));
    }

    private void assertError(MockHttpServletResponse response, int status, String error) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        assertThat(json(response).get("error").asString()).isEqualTo(error);
    }

    private User user(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        UUID id = id(call(post("/auth/register"),
                Map.of("email", email, "password", "s3cret1234", "displayName", name), null));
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
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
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
