package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import java.sql.ResultSet;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Full-text issue search (ADR-053): REST {@code q}, tenant scope, trash, pagination, the GIN index. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture")
class IssueTextSearchIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;

    private String alice;
    private String project;
    private String sibling;

    @BeforeEach
    void setUp() throws Exception {
        alice = login("s-" + UUID.randomUUID() + "@example.com");
        String org = id(call(post("/organizations"), Map.of("name", "S", "slug", "ts-" + UUID.randomUUID()
                .toString().substring(0, 8)), alice));
        project = newProject(org, "SRC");
        sibling = newProject(org, "SIB");
        issue(project, "Checkout page times out", "Payment provider takes 30s on staging");
        issue(project, "Login is slow", "Users wait on the CHECKOUT redirect");
        issue(project, "Dark mode", "Colors are wrong in settings");
        issue(project, "Checkout button misaligned", "Flaky on Safari");
        issue(sibling, "Checkout everywhere", "the sibling project must never show up");
    }

    @Test
    void findsWordsInTitleOrDescriptionCaseInsensitively() throws Exception {
        assertThat(titles("checkout")).containsExactlyInAnyOrder("Checkout page times out", "Login is slow",
                "Checkout button misaligned");
        assertThat(titles("SAFARI")).containsExactly("Checkout button misaligned");
        assertThat(titles("nothing-matches-this")).isEmpty();
    }

    @Test
    void webSearchSyntaxPhrasesExclusionsAndOr() throws Exception {
        assertThat(titles("\"times out\"")).containsExactly("Checkout page times out");
        assertThat(titles("checkout -flaky -redirect")).containsExactly("Checkout page times out");
        assertThat(titles("safari or settings")).containsExactlyInAnyOrder("Checkout button misaligned", "Dark mode");
    }

    @Test
    void combinesWithTheOtherFiltersAndExcludesTrash() throws Exception {
        String bug = issue(project, "Checkout crash", "critical");
        ok(call(delete("/issues/" + bug).param("expectedVersion", "0"), null, alice));

        assertThat(titles("checkout")).doesNotContain("Checkout crash");
        assertThat(json(call(get(issues(project)).param("q", "checkout").param("status", "DONE"), null, alice))
                .get("items")).isEmpty();
    }

    @Test
    void neverReachesAnotherProject() throws Exception {
        assertThat(titles("everywhere")).isEmpty();
        assertThat(titles("checkout")).doesNotContain("Checkout everywhere");
    }

    @Test
    void hostileQueryTextIsJustText() throws Exception {
        for (String q : List.of("a & | ! ( ) :* <-> '", "'); DROP TABLE issues; --", "\\\\", "((((", "!!!")) {
            MockHttpServletResponse r = call(get(issues(project)).param("q", q), null, alice);
            assertThat(r.getStatus()).as(q).isEqualTo(200);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issues WHERE project_id = ?::uuid", Long.class, project))
                .isEqualTo(4);
    }

    @Test
    void tooLongIs400WithoutEchoAndBlankMeansNoFilter() throws Exception {
        MockHttpServletResponse r = call(get(issues(project)).param("q", "x".repeat(201)), null, alice);
        assertThat(r.getStatus()).isEqualTo(400);
        assertThat(objectMapper.readTree(r.getContentAsString()).get("error").asString()).isEqualTo("invalid_request");
        assertThat(r.getContentAsString()).doesNotContain("xxxxxxxx");
        assertThat(json(call(get(issues(project)).param("q", "   "), null, alice)).get("items")).hasSize(4);
    }

    @Test
    void aCursorBelongsToItsQuery() throws Exception {
        JsonNode first = json(call(get(issues(project)).param("q", "checkout").param("limit", "1"), null, alice));
        String cursor = first.get("nextCursor").asString();
        JsonNode second = json(call(get(issues(project)).param("q", "checkout").param("limit", "1")
                .param("cursor", cursor), null, alice));
        assertThat(second.get("items").get(0).get("title").asString())
                .isNotEqualTo(first.get("items").get(0).get("title").asString());

        MockHttpServletResponse other = call(get(issues(project)).param("q", "safari").param("cursor", cursor), null,
                alice);
        assertThat(other.getStatus()).isEqualTo(400);
    }

    /** ADR-012/053: the search must use the GIN index, scoped by project - never scan every tenant's issues. */
    @Test
    void usesTheProjectScopedGinIndex() throws Exception {
        // Realistic shape: thousands of issues in the project, three matching. On a 4-row table
        // the planner may legitimately walk the created_at index and filter - that proves nothing.
        jdbc.update("INSERT INTO issues (project_id, number, title, description, creator_id, created_at, updated_at) "
                + "SELECT i.project_id, 1000 + g, 'filler ' || g, 'nothing to see', i.creator_id, "
                + "now() - g * interval '1 minute', now() FROM generate_series(1, 5000) g, "
                + "(SELECT project_id, creator_id FROM issues WHERE project_id = ?::uuid LIMIT 1) i", project);
        adminJdbc().execute("ANALYZE issues");   // a role that does not own the table only gets a warning
        SqlCapture.clear();
        call(get(issues(project)).param("q", "checkout"), null, alice);
        String sql = SqlCapture.statements().stream()
                .filter(s -> s.contains("from issues") && s.contains("issue_text_matches"))
                .reduce((a, b) -> b).orElseThrow();

        String plan = jdbc.execute((ConnectionCallback<String>) connection -> {
            StringBuilder out = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + sql)) {
                explain.setObject(1, UUID.fromString(project));
                explain.setString(2, "checkout");
                explain.setInt(3, 21);
                try (ResultSet rs = explain.executeQuery()) {
                    while (rs.next()) {
                        out.append(rs.getString(1)).append('\n');
                    }
                }
            }
            return out.toString();
        });

        assertThat(plan).as("plan for:%n%s%n%s", sql, plan).contains("ix_issues_text_search")
                .contains("project_id");
    }

    // --- helpers

    private List<String> titles(String q) throws Exception {
        JsonNode page = json(call(get(issues(project)).param("q", q), null, alice));
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(i -> titles.add(i.get("title").asString()));
        return titles;
    }

    private String issues(String projectId) {
        return "/projects/" + projectId + "/issues";
    }

    private String issue(String projectId, String title, String description) throws Exception {
        return id(call(post("/issues"), Map.of("projectId", projectId, "title", title, "description", description),
                alice));
    }

    private String newProject(String organization, String key) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", organization, "name", key, "key", key,
                "visibility", "ORGANIZATION"), alice));
    }

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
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
