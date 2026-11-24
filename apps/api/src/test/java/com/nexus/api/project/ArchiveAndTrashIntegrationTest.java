package com.nexus.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.6 / ADR-017: archived projects are read-only; trashed issues are invisible and restorable. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ArchiveAndTrashIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ProjectAccessService projectAccess;

    private User owner;
    private User member;
    private UUID org;
    private UUID project;
    private UUID issue;

    @BeforeEach
    void setUp() throws Exception {
        owner = user("owner");
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "a-" + suffix()), owner));
        member = user("member");
        status(call(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner), 201);
        project = id(call(post("/projects"),
                Map.of("organizationId", org, "name", "P", "key", "ARC", "visibility", "ORGANIZATION"), owner));
        issue = id(call(post("/issues"), Map.of("projectId", project, "title", "I"), owner));
    }

    // --- archive

    @Test
    void archivedProjectLeavesTheDefaultListingButStaysReadable() throws Exception {
        JsonNode archived = json(call(post("/projects/" + project + "/archive"), null, owner));
        assertThat(archived.get("archived").asBoolean()).isTrue();

        assertThat(projectIds("")).doesNotContain(project);
        assertThat(projectIds("?archived=true")).containsExactly(project);
        assertThat(json(call(get("/projects/" + project), null, member)).get("archived").asBoolean()).isTrue();
        status(call(get("/issues/" + issue), null, member), 200);
        status(call(get("/projects/" + project + "/issues"), null, member), 200);
    }

    @Test
    void activeContentTransactionPreventsArchivingUntilItCompletes() {
        try (var executor = Executors.newSingleThreadExecutor()) {
            transactions.executeWithoutResult(content -> {
                projectAccess.requireActive(project);
                var archive = executor.submit(() -> transactions.executeWithoutResult(archiving -> {
                    jdbc.execute("SET LOCAL lock_timeout = '250ms'");
                    jdbc.update("UPDATE projects SET archived_at = now() WHERE id = ?", project);
                }));

                assertThatThrownBy(() -> archive.get(10, TimeUnit.SECONDS))
                        .rootCause().isInstanceOfSatisfying(SQLException.class,
                                error -> assertThat(error.getSQLState()).isEqualTo("55P03"));
            });
        }
    }

    @Test
    void everyContentWriteIntoAnArchivedProjectIs409AndWritesNothing() throws Exception {
        UUID label = id(call(post("/projects/" + project + "/labels"), Map.of("name", "Bug"), owner));
        UUID comment = id(call(post("/issues/" + issue + "/comments"), Map.of("body", "hi"), owner));
        status(call(post("/projects/" + project + "/archive"), null, owner), 200);
        String before = snapshot();

        Map<String, MockHttpServletResponse> attempts = new LinkedHashMap<>();
        attempts.put("create issue", call(post("/issues"), Map.of("projectId", project, "title", "x"), owner));
        attempts.put("change status", call(patch("/issues/" + issue + "/status"),
                Map.of("status", "TODO", "expectedVersion", 0), owner));
        attempts.put("edit details", call(patch("/issues/" + issue), Map.of("title", "y", "expectedVersion", 0), owner));
        attempts.put("assign", call(put("/issues/" + issue + "/assignee"),
                map("assigneeId", member.id, "expectedVersion", 0), owner));
        attempts.put("add comment", call(post("/issues/" + issue + "/comments"), Map.of("body", "x"), owner));
        attempts.put("edit comment", call(patch("/issues/" + issue + "/comments/" + comment),
                Map.of("body", "z", "expectedVersion", 0), owner));
        attempts.put("delete comment", call(delete("/issues/" + issue + "/comments/" + comment), null, owner));
        attempts.put("create label", call(post("/projects/" + project + "/labels"), Map.of("name", "New"), owner));
        attempts.put("rename label", call(patch("/projects/" + project + "/labels/" + label), Map.of("name", "B2"), owner));
        attempts.put("delete label", call(delete("/projects/" + project + "/labels/" + label), null, owner));
        attempts.put("attach label", call(post("/issues/" + issue + "/labels/" + label), null, owner));
        attempts.put("detach label", call(delete("/issues/" + issue + "/labels/" + label), null, owner));
        attempts.put("trash issue", call(delete("/issues/" + issue + "?expectedVersion=0"), null, owner));

        List<String> wrong = new ArrayList<>();
        for (var e : attempts.entrySet()) {
            MockHttpServletResponse r = e.getValue();
            if (r.getStatus() != 409 || !"project_archived".equals(json(r).get("error").asString())) {
                wrong.add(e.getKey() + " -> " + r.getStatus() + " " + r.getContentAsString());
            }
        }
        assertThat(wrong).as("writes not blocked").isEmpty();
        assertThat(snapshot()).as("database changed").isEqualTo(before);
    }

    @Test
    void accessGovernanceStillWorksWhileArchived() throws Exception {
        status(call(post("/projects/" + project + "/archive"), null, owner), 200);
        status(call(post("/projects/" + project + "/members"), Map.of("email", member.email), owner), 201);
        status(call(patch("/projects/" + project + "/visibility"), Map.of("visibility", "PRIVATE"), owner), 200);
    }

    @Test
    void restoringMakesItWritableAgainAndOnlyManagersArchive() throws Exception {
        assertThat(call(post("/projects/" + project + "/archive"), null, member).getStatus()).isEqualTo(403);
        status(call(post("/projects/" + project + "/archive"), null, owner), 200);
        status(call(post("/projects/" + project + "/restore"), null, owner), 200);
        status(call(post("/issues"), Map.of("projectId", project, "title", "after restore"), owner), 201);
        assertThat(projectIds("")).contains(project);
    }

    // --- trash

    @Test
    void trashedIssueIsTheNonexistent404ForEveryoneAndLeavesTheListing() throws Exception {
        status(call(delete("/issues/" + issue + "?expectedVersion=0"), null, owner), 204);

        for (User u : List.of(owner, member)) {
            MockHttpServletResponse trashed = call(get("/issues/" + issue), null, u);
            MockHttpServletResponse missing = call(get("/issues/" + UUID.randomUUID()), null, u);
            assertThat(trashed.getStatus()).isEqualTo(404);
            assertThat(withoutTimestamp(trashed)).isEqualTo(withoutTimestamp(missing));
        }
        assertThat(json(call(get("/projects/" + project + "/issues"), null, owner)).get("items")).isEmpty();
        status(call(patch("/issues/" + issue), Map.of("title", "edit", "expectedVersion", 1), owner), 404);
        status(call(post("/issues/" + issue + "/comments"), Map.of("body", "x"), member), 404);
    }

    @Test
    void managersSeeTheTrashAndRestoreVersionChecked() throws Exception {
        status(call(delete("/issues/" + issue + "?expectedVersion=0"), null, owner), 204);

        JsonNode trash = json(call(get("/projects/" + project + "/issues/trash"), null, owner));
        assertThat(trash.get("items").findValuesAsString("id")).containsExactly(issue.toString());
        assertThat(call(get("/projects/" + project + "/issues/trash"), null, member).getStatus()).isEqualTo(403);

        assertError(call(post("/issues/" + issue + "/restore"), Map.of("expectedVersion", 0), owner), 409, "version_conflict");
        assertThat(call(post("/issues/" + issue + "/restore"), Map.of("expectedVersion", 1), member).getStatus())
                .isEqualTo(403);
        JsonNode restored = json(call(post("/issues/" + issue + "/restore"), Map.of("expectedVersion", 1), owner));
        assertThat(restored.get("version").asLong()).isEqualTo(2);
        status(call(get("/issues/" + issue), null, member), 200);
    }

    @Test
    void onlyManagersTrashAndAStaleVersionNeverTrashes() throws Exception {
        assertError(call(delete("/issues/" + issue + "?expectedVersion=0"), null, member), 403, "forbidden");
        status(call(patch("/issues/" + issue), Map.of("title", "changed meanwhile", "expectedVersion", 0), member), 200);

        assertError(call(delete("/issues/" + issue + "?expectedVersion=0"), null, owner), 409, "version_conflict");
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL FROM issues WHERE id = ?", Boolean.class, issue)).isTrue();
    }

    // --- helpers

    private record User(UUID id, String email, String bearer) {
    }

    /** Everything a blocked write could have touched in this project. */
    private String snapshot() {
        return jdbc.queryForList("SELECT 'i', id::text, title, status, version::text, coalesce(assignee_id::text,'') "
                + "FROM issues WHERE project_id = ? UNION ALL SELECT 'c', id::text, body, '', version::text, '' "
                + "FROM issue_comments WHERE issue_id = ? UNION ALL SELECT 'l', id::text, name, color, '', '' "
                + "FROM issue_labels WHERE project_id = ? UNION ALL SELECT 'a', issue_id::text, label_id::text, '', '', '' "
                + "FROM issue_label_assignments WHERE issue_id = ? ORDER BY 1, 2", project, issue, project, issue).toString();
    }

    private List<UUID> projectIds(String query) throws Exception {
        List<UUID> ids = new ArrayList<>();
        json(call(get("/organizations/" + org + "/projects" + query), null, owner)).get("items")
                .forEach(n -> ids.add(UUID.fromString(n.get("id").asString())));
        return ids;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static MockHttpServletRequestBuilder get(String url) {
        return MockMvcRequestBuilders.get(url);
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
