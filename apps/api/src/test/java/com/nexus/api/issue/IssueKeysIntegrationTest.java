package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.TestFlyway;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.7 / ADR-018: human issue keys KEY-number. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class IssueKeysIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DataSource dataSource;

    private String owner;
    private String member;
    private UUID org;
    private UUID project;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("owner");
        org = id(call(post("/organizations"), Map.of("name", "K", "slug", "k-" + suffix()), owner));
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login("member", memberEmail);
        call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner);
        project = id(call(post("/projects"),
                Map.of("organizationId", org, "name", "N", "key", "NEXUS", "visibility", "ORGANIZATION"), owner));
    }

    @Test
    void numbersArePerProjectSequentialAndShownAsKeys() throws Exception {
        UUID other = id(call(post("/projects"),
                Map.of("organizationId", org, "name", "O", "key", "OPS", "visibility", "ORGANIZATION"), owner));

        assertThat(create(project).get("key").asString()).isEqualTo("NEXUS-1");
        assertThat(create(project).get("key").asString()).isEqualTo("NEXUS-2");
        assertThat(create(other).get("key").asString()).isEqualTo("OPS-1");   // independent sequence
        JsonNode third = create(project);
        assertThat(third.get("number").asInt()).isEqualTo(3);

        JsonNode listed = json(call(get("/projects/" + project + "/issues"), null, member)).get("items").get(0);
        assertThat(listed.get("key").asString()).isEqualTo("NEXUS-3");
        assertThat(json(call(get("/issues/" + third.get("id").asString()), null, member)).get("key").asString())
                .isEqualTo("NEXUS-3");
    }

    @Test
    void aFailedCreationDoesNotBurnANumber() throws Exception {
        create(project);                                                                   // NEXUS-1
        assertThat(call(post("/issues"), Map.of("projectId", project, "title", "  "), owner).getStatus()).isEqualTo(400);
        assertThat(call(post("/issues"), Map.of("projectId", project, "title", "t", "priority", "NOPE"), owner)
                .getStatus()).isEqualTo(400);
        assertThat(create(project).get("key").asString()).isEqualTo("NEXUS-2");          // no gap
    }

    @Test
    void trashedNumbersAreNeverReused() throws Exception {
        JsonNode first = create(project);
        assertThat(call(delete("/issues/" + first.get("id").asString() + "?expectedVersion=0"), null, owner).getStatus())
                .isEqualTo(204);
        assertThat(create(project).get("key").asString()).isEqualTo("NEXUS-2");
    }

    @Test
    void lookupByKeyIsCaseInsensitiveAndEveryMissIsTheSame404() throws Exception {
        JsonNode issue = create(project);
        assertThat(json(call(get("/organizations/" + org + "/issues/nexus-1"), null, member)).get("id").asString())
                .isEqualTo(issue.get("id").asString());

        UUID secret = id(call(post("/projects"), Map.of("organizationId", org, "name", "S", "key", "SEC"), owner));
        create(secret);                                                                    // SEC-1, PRIVATE
        String stranger = login("stranger");

        String baseline = withoutTimestamp(call(get("/organizations/" + org + "/issues/NEXUS-99"), null, member));
        for (MockHttpServletResponse miss : new MockHttpServletResponse[] {
                call(get("/organizations/" + org + "/issues/NOPE-1"), null, member),        // unknown project key
                call(get("/organizations/" + org + "/issues/SEC-1"), null, member),         // private project
                call(get("/organizations/" + org + "/issues/NEXUS-1"), null, stranger)}) {  // not a member
            assertThat(miss.getStatus()).isEqualTo(404);
            assertThat(withoutTimestamp(miss)).isEqualTo(baseline);
        }
        assertThat(call(get("/organizations/" + org + "/issues/not-a-key"), null, member).getStatus()).isEqualTo(400);
    }

    @Test
    void migrationNumbersExistingIssuesPerProjectInCreationOrder() {
        String schema = "v10_check_" + System.nanoTime();
        SingleConnectionDataSource own = TestFlyway.connection(infrastructureProperties(), schema);
        JdbcTemplate j = new JdbcTemplate(own);
        try {
            TestFlyway.configure(dataSource, schema).target("9").load().migrate();
            j.update("INSERT INTO users (id, email, password_hash, display_name) VALUES "
                    + "('00000000-0000-0000-0000-000000000001', 'o@example.com', 'x', 'O')");
            j.update("INSERT INTO organizations (id, name, slug) VALUES ('00000000-0000-0000-0000-000000000002', 'O', 'o-org')");
            j.update("INSERT INTO projects (id, organization_id, name, key) VALUES "
                    + "('00000000-0000-0000-0000-00000000000a', '00000000-0000-0000-0000-000000000002', 'A', 'AAA'),"
                    + "('00000000-0000-0000-0000-00000000000b', '00000000-0000-0000-0000-000000000002', 'B', 'BBB')");
            for (String[] row : new String[][] {{"a", "2026-01-01"}, {"b", "2026-01-02"}, {"a", "2026-01-03"},
                    {"a", "2026-01-02"}}) {
                j.update("INSERT INTO issues (project_id, title, creator_id, created_at) VALUES "
                        + "(?::uuid, 't', '00000000-0000-0000-0000-000000000001', ?::timestamptz)",
                        "00000000-0000-0000-0000-00000000000" + row[0], row[1]);
            }

            TestFlyway.configure(dataSource, schema).load().migrate();

            assertThat(j.queryForList("SELECT number FROM issues WHERE project_id = "
                    + "'00000000-0000-0000-0000-00000000000a' ORDER BY created_at", Integer.class)).containsExactly(1, 2, 3);
            assertThat(j.queryForObject("SELECT next_issue_number FROM projects WHERE key = 'AAA'", Integer.class))
                    .isEqualTo(4);
            assertThat(j.queryForObject("SELECT next_issue_number FROM projects WHERE key = 'BBB'", Integer.class))
                    .isEqualTo(2);
        } finally {
            j.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            own.destroy();
        }
    }

    // --- helpers

    private JsonNode create(UUID projectId) throws Exception {
        MockHttpServletResponse r = call(post("/issues"), Map.of("projectId", projectId, "title", "T"), owner);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return json(r);
    }

    private static MockHttpServletRequestBuilder get(String url) {
        return MockMvcRequestBuilders.get(url);
    }

    private String login(String name) throws Exception {
        return login(name, name + "-" + UUID.randomUUID() + "@example.com");
    }

    private String login(String name, String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", name), null);
        return "Bearer " + json(call(post("/auth/login"), Map.of("email", email, "password", "s3cret1234"), null))
                .get("accessToken").asString();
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

    private UUID id(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return UUID.fromString(json(r).get("id").asString());
    }

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        return objectMapper.readTree(r.getContentAsString());
    }

    private String withoutTimestamp(MockHttpServletResponse r) throws Exception {
        var node = (tools.jackson.databind.node.ObjectNode) json(r);
        node.remove("timestamp");
        return node.toString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
