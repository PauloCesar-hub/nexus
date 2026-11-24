package com.nexus.api.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import jakarta.persistence.EntityManagerFactory;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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

/** ROADMAP 2.1 / ADR-012: listings, keyset pagination, filters, tenancy, N+1 and index usage. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture"})
class ListingIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private String alice;
    private UUID aliceOrg;
    private UUID aliceProject;

    @BeforeEach
    void setUp() throws Exception {
        alice = login("alice");
        aliceOrg = create("/organizations", Map.of("name", "A", "slug", "a-" + suffix()), alice);
        aliceProject = create("/projects", Map.of("organizationId", aliceOrg, "name", "P", "key", "PRJ"), alice);
    }

    // --- pagination mechanics

    @Test
    void walksAllIssuesNewestFirstExactlyOnce() throws Exception {
        List<UUID> created = createIssues(25);

        List<List<UUID>> pages = walk("/projects/" + aliceProject + "/issues?limit=10", alice);

        assertThat(pages).extracting(List::size).containsExactly(10, 10, 5);
        assertThat(pages.stream().flatMap(List::stream).toList()).isEqualTo(reversed(created));
    }

    @Test
    void insertingWhileBrowsingNeitherDuplicatesNorSkips() throws Exception {
        List<UUID> created = createIssues(15);
        JsonNode first = getJson("/projects/" + aliceProject + "/issues?limit=10", alice);

        createIssues(3);   // offset pagination would now shift page 2 by three rows

        JsonNode second = getJson("/projects/" + aliceProject + "/issues?limit=10&cursor="
                + first.get("nextCursor").asString(), alice);
        List<UUID> seen = new ArrayList<>(ids(first));
        seen.addAll(ids(second));
        assertThat(seen).isEqualTo(reversed(created));
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void rowsWithIdenticalTimestampsAreAllReturnedOnceAcrossTinyPages() throws Exception {
        createIssues(1);   // gives the INSERT ... SELECT below a valid creator_id
        Instant sameInstant = Instant.parse("2026-01-01T00:00:00Z");
        Set<UUID> inserted = new HashSet<>();
        for (int i = 0; i < 7; i++) {
            UUID id = UUID.randomUUID();
            inserted.add(id);
            jdbc.update("INSERT INTO issues (id, project_id, number, title, status, priority, creator_id, created_at, "
                            + "updated_at, version) SELECT ?, ?, " + (1000 + i) + ", 'tie', 'BACKLOG', 'MEDIUM', "
                            + "creator_id, ?, ?, 0 "
                            + "FROM issues WHERE project_id = ? LIMIT 1", id, aliceProject, java.sql.Timestamp.from(sameInstant),
                    java.sql.Timestamp.from(sameInstant), aliceProject);
        }

        List<UUID> all = walk("/projects/" + aliceProject + "/issues?limit=2", alice).stream()
                .flatMap(List::stream).toList();

        assertThat(all).doesNotHaveDuplicates().containsAll(inserted);
    }

    @Test
    void sortAndFiltersWork() throws Exception {
        List<UUID> created = createIssues(6);
        // BACKLOG -> DONE is not a legal move (ADR-015): go through IN_PROGRESS.
        changeStatus(created.get(1), "IN_PROGRESS");
        changeStatus(created.get(1), "DONE");
        changeStatus(created.get(4), "IN_PROGRESS");
        changeStatus(created.get(4), "DONE");

        assertThat(ids(getJson("/projects/" + aliceProject + "/issues?sort=createdAt", alice)))
                .isEqualTo(created);
        assertThat(ids(getJson("/projects/" + aliceProject + "/issues?status=done", alice)))
                .containsExactly(created.get(4), created.get(1));
        assertThat(ids(getJson("/projects/" + aliceProject + "/issues?status=DONE&status=BACKLOG&priority=HIGH",
                alice))).isEmpty();
        // updatedAt: the two changed issues are the most recently updated
        assertThat(ids(getJson("/projects/" + aliceProject + "/issues?sort=-updatedAt&limit=2", alice)))
                .containsExactly(created.get(4), created.get(1));
    }

    @Test
    void cursorCannotBeReusedWithADifferentSortOrFilter() throws Exception {
        createIssues(3);
        String cursor = getJson("/projects/" + aliceProject + "/issues?limit=1", alice).get("nextCursor").asString();

        assertError("/projects/" + aliceProject + "/issues?limit=1&sort=createdAt&cursor=" + cursor, 400, "invalid_cursor");
        assertError("/projects/" + aliceProject + "/issues?limit=1&status=DONE&cursor=" + cursor, 400, "invalid_cursor");
        assertError("/projects/" + aliceProject + "/issues?cursor=garbage", 400, "invalid_cursor");
        assertError("/projects/" + aliceProject + "/issues?limit=0", 400, "invalid_request");
        assertError("/projects/" + aliceProject + "/issues?limit=101", 400, "invalid_request");
        assertError("/projects/" + aliceProject + "/issues?sort=title", 400, "invalid_request");
        assertError("/projects/" + aliceProject + "/issues?status=OPEN", 400, "invalid_request");
    }

    // --- the other listings

    @Test
    void myOrganizationsListsOnlyOrganizationsIAmAMemberOf() throws Exception {
        UUID second = create("/organizations", Map.of("name", "A2", "slug", "a2-" + suffix()), alice);
        String bob = login("bob");
        create("/organizations", Map.of("name", "B", "slug", "b-" + suffix()), bob);

        assertThat(ids(getJson("/organizations", alice))).containsExactly(second, aliceOrg);
    }

    @Test
    void organizationProjectsArePaginated() throws Exception {
        UUID p2 = create("/projects", Map.of("organizationId", aliceOrg, "name", "P2", "key", "PRJB"), alice);
        UUID p3 = create("/projects", Map.of("organizationId", aliceOrg, "name", "P3", "key", "PRJC"), alice);

        List<List<UUID>> pages = walk("/organizations/" + aliceOrg + "/projects?limit=2", alice);

        assertThat(pages.stream().flatMap(List::stream).toList()).containsExactly(p3, p2, aliceProject);
    }

    // --- tenancy (same rules as TenantIsolationIntegrationTest)

    @Test
    void anotherTenantCannotListAndGetsTheNonexistent404() throws Exception {
        createIssues(2);
        String bob = login("bob");
        create("/organizations", Map.of("name", "B", "slug", "b-" + suffix()), bob);

        MockHttpServletResponse issuesOfAlice = perform(get("/projects/" + aliceProject + "/issues"), bob);
        MockHttpServletResponse issuesOfNothing = perform(get("/projects/" + UUID.randomUUID() + "/issues"), bob);
        assertThat(issuesOfAlice.getStatus()).isEqualTo(404);
        assertThat(withoutTimestamp(issuesOfAlice)).isEqualTo(withoutTimestamp(issuesOfNothing));

        MockHttpServletResponse projectsOfAlice = perform(get("/organizations/" + aliceOrg + "/projects"), bob);
        MockHttpServletResponse projectsOfNothing = perform(get("/organizations/" + UUID.randomUUID() + "/projects"), bob);
        assertThat(projectsOfAlice.getStatus()).isEqualTo(404);
        assertThat(withoutTimestamp(projectsOfAlice)).isEqualTo(withoutTimestamp(projectsOfNothing));
    }

    // --- performance properties

    @Test
    void queryCountDoesNotGrowWithPageSize() throws Exception {
        createIssues(60);
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        // Warm the access caches first (ADR-033/034): both measurements must run in the same
        // state, or the first one also pays the cache loads and the comparison means nothing.
        getJson("/projects/" + aliceProject + "/issues?limit=1", alice);

        stats.clear();
        getJson("/projects/" + aliceProject + "/issues?limit=5", alice);
        long small = stats.getPrepareStatementCount();

        stats.clear();
        getJson("/projects/" + aliceProject + "/issues?limit=50", alice);
        long large = stats.getPrepareStatementCount();

        // Equal counts = no N+1. The absolute budget is explicit so a NEW query is a
        // conscious decision: project (access - also yields the key, ROADMAP 2.9),
        // org membership, project membership (PRIVATE), issue page, labels batch
        // (ADR-016), plus the indexed account status check for a local JWT.
        assertThat(large).as("statements for 5 vs 50 rows").isEqualTo(small).isLessThanOrEqualTo(6);
    }

    @Test
    void theGeneratedListingSqlIsServedByTheCompositeIndexWithoutASort() throws Exception {
        createIssues(3);
        // Plans are only meaningful with realistic volume and fresh statistics: on a
        // 3-row table the planner may pick ANY index starting with project_id (e.g.
        // uq_issues_project_number, V10) plus a Sort - their costs are a coin flip.
        jdbc.update("INSERT INTO issues (project_id, number, title, creator_id, created_at, updated_at) "
                + "SELECT i.project_id, 1000 + g, 'bulk', i.creator_id, now() - g * interval '1 minute', now() "
                + "FROM generate_series(1, 300) g, (SELECT project_id, creator_id FROM issues WHERE project_id = ? "
                + "LIMIT 1) i", aliceProject);
        jdbc.execute("ANALYZE issues");
        String cursor = getJson("/projects/" + aliceProject + "/issues?limit=1", alice).get("nextCursor").asString();

        SqlCapture.clear();
        getJson("/projects/" + aliceProject + "/issues?limit=1&cursor=" + cursor, alice);
        String sql = SqlCapture.statements().stream()
                .filter(s -> s.contains("from issues") && s.contains("order by"))
                .reduce((a, b) -> b).orElseThrow();

        String plan = explainBound(sql);
        org.slf4j.LoggerFactory.getLogger(getClass()).info("Listing SQL:\n{}\nPlan:\n{}", sql, plan);

        assertThat(plan).as("plan for:%n%s%n%s", sql, plan).contains("idx_issues_project_created")
                .doesNotContain("Sort");
    }

    // --- helpers

    /**
     * EXPLAIN the exact SQL Hibernate produced, with real values bound, and
     * sequential scans disabled (a tiny test table would otherwise make a seq
     * scan "cheaper" and hide whether the index is usable at all).
     * Parameter order in the generated SQL: project, cursor ts, cursor id, limit.
     */
    private String explainBound(String hibernateSql) {
        assertThat(hibernateSql.chars().filter(c -> c == '?').count()).as("placeholders in %s", hibernateSql)
                .isEqualTo(4);
        return jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder plan = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + hibernateSql)) {
                explain.setObject(1, aliceProject);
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

    private List<List<UUID>> walk(String firstUrl, String bearer) throws Exception {
        List<List<UUID>> pages = new ArrayList<>();
        JsonNode page = getJson(firstUrl, bearer);
        pages.add(ids(page));
        while (!page.get("nextCursor").isNull()) {
            page = getJson(firstUrl + "&cursor=" + page.get("nextCursor").asString(), bearer);
            pages.add(ids(page));
        }
        return pages;
    }

    private List<UUID> createIssues(int count) throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(create("/issues", Map.of("projectId", aliceProject, "title", "Issue " + i), alice));
        }
        return ids;
    }

    private void changeStatus(UUID issueId, String status) throws Exception {
        long version = getJson("/issues/" + issueId, alice).get("version").asLong();
        assertThat(perform(json(patch("/issues/" + issueId + "/status"),
                Map.of("status", status, "expectedVersion", version)), alice).getStatus()).isEqualTo(200);
    }

    private void assertError(String url, int status, String error) throws Exception {
        MockHttpServletResponse response = perform(get(url), alice);
        assertThat(response.getStatus()).as(url).isEqualTo(status);
        assertThat(objectMapper.readTree(response.getContentAsString()).get("error").asString()).as(url).isEqualTo(error);
    }

    private static List<UUID> ids(JsonNode page) {
        List<UUID> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(UUID.fromString(item.get("id").asString())));
        return ids;
    }

    private static List<UUID> reversed(List<UUID> list) {
        List<UUID> copy = new ArrayList<>(list);
        java.util.Collections.reverse(copy);
        return copy;
    }

    private JsonNode getJson(String url, String bearer) throws Exception {
        MockHttpServletResponse response = perform(get(url), bearer);
        assertThat(response.getStatus()).as("%s -> %s", url, response.getContentAsString()).isEqualTo(200);
        return objectMapper.readTree(response.getContentAsString());
    }

    private String withoutTimestamp(MockHttpServletResponse response) throws Exception {
        var node = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(response.getContentAsString());
        node.remove("timestamp");
        return node.toString();
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer)).andReturn().getResponse();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
    }

    private UUID create(String url, Object body, String bearer) throws Exception {
        MockHttpServletResponse response = perform(json(post(url), body), bearer);
        assertThat(response.getStatus()).as("%s -> %s", url, response.getContentAsString()).isEqualTo(201);
        return UUID.fromString(objectMapper.readTree(response.getContentAsString()).get("id").asString());
    }

    private String login(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        mockMvc.perform(json(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", name)));
        String body = mockMvc.perform(json(post("/auth/login"), Map.of("email", email, "password", "s3cret1234")))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + objectMapper.readTree(body).get("accessToken").asString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
