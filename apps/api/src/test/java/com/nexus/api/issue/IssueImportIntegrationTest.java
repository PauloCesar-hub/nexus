package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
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

/** ADR-074: the repository link and the import of issues. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class IssueImportIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private OutboxRelay outboxRelay;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private User owner;
    private User member;
    private UUID org;
    private UUID project;

    @BeforeEach
    void setUp() throws Exception {
        owner = user("owner");
        member = user("member");
        org = organization(owner);
        status(call(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner), 201);
        project = project(org, "IMP", owner);
    }

    // --- import

    @Test
    void importsStatusPriorityDateAndLabelsWithTheImporterAsCreator() throws Exception {
        status(call(post("/projects/" + project + "/labels"), Map.of("name", "Bug", "color", "#AA0000"), owner), 201);

        JsonNode result = imported(project, false, List.of(
                map("externalId", "https://github.com/o/r/issues/7", "title", "Old", "description", "<b>body</b>\nline",
                        "status", "DONE", "priority", "HIGH", "createdAt", "2020-01-02T03:04:05Z", "labels",
                        List.of(Map.of("name", "bug"), Map.of("name", " UI ", "color", "#00ff00"), Map.of("name", "ui"))),
                item("https://github.com/o/r/issues/8", "Plain")));

        assertThat(result.get("created").asInt()).isEqualTo(2);
        assertThat(result.get("alreadyImported").asInt()).isZero();
        assertThat(texts(result.get("newLabels"))).containsExactly("UI");   // "bug" is the project's "Bug"
        assertThat(result.get("items").get(0).get("key").asString()).isEqualTo("IMP-1");

        JsonNode issue = json(call(get("/organizations/" + org + "/issues/IMP-1"), null, owner));
        assertThat(issue.get("title").asString()).isEqualTo("Old");
        assertThat(issue.get("description").asString()).isEqualTo("<b>body</b>\nline");
        assertThat(issue.get("status").asString()).isEqualTo("DONE");
        assertThat(issue.get("priority").asString()).isEqualTo("HIGH");
        assertThat(issue.get("createdAt").asString()).startsWith("2020-01-02T03:04:05");
        assertThat(issue.get("updatedAt").asString()).doesNotStartWith("2020");
        assertThat(issue.get("creatorId").asString()).isEqualTo(owner.id.toString());
        assertThat(issue.get("assigneeId").isNull()).isTrue();
        assertThat(issue.get("labels").size()).isEqualTo(2);
        assertThat(issue.get("labels").get(0).get("name").asString()).isEqualTo("Bug");
        assertThat(issue.get("labels").get(0).get("color").asString()).isEqualTo("#AA0000");   // not overwritten

        JsonNode plain = json(call(get("/organizations/" + org + "/issues/IMP-2"), null, owner));
        assertThat(plain.get("status").asString()).isEqualTo("BACKLOG");
        assertThat(plain.get("priority").asString()).isEqualTo("MEDIUM");
    }

    @Test
    void aRepeatedImportCreatesNothingEvenWhenTheIssueIsInTheTrash() throws Exception {
        List<Map<String, Object>> items = List.of(item("a", "A"), item("b", "B"), item("a", "A again"));
        JsonNode first = imported(project, false, items);
        assertThat(first.get("created").asInt()).as("the same id twice in one batch").isEqualTo(2);
        UUID issue = jdbc.queryForObject("SELECT id FROM issues WHERE project_id = ? AND number = 1", UUID.class, project);
        status(call(delete("/issues/" + issue + "?expectedVersion=0"), null, owner), 204);

        JsonNode second = imported(project, false, items);

        assertThat(second.get("created").asInt()).isZero();
        assertThat(second.get("alreadyImported").asInt()).isEqualTo(3);
        assertThat(issues(project)).isEqualTo(2);
        // The same id from another platform, or in another project, is another issue.
        assertThat(json(send(project, "GITLAB", false, items, owner)).get("created").asInt()).isEqualTo(2);
        assertThat(imported(project(org, "TWO", owner), false, items).get("created").asInt()).isEqualTo(2);
    }

    @Test
    void aDryRunWritesNothingAndAgreesWithTheImport() throws Exception {
        List<Map<String, Object>> items = List.of(
                map("externalId", "1", "title", "A", "labels", List.of(Map.of("name", "Bug"), Map.of("name", "bug"))),
                item("2", "B"), item("2", "B"));
        String before = fingerprint();

        JsonNode preview = imported(project, true, items);

        assertThat(fingerprint()).isEqualTo(before);
        JsonNode real = imported(project, false, items);
        for (String field : List.of("created", "alreadyImported", "newLabels")) {
            assertThat(preview.get(field)).as(field).isEqualTo(real.get(field));
        }
        assertThat(preview.get("created").asInt()).isEqualTo(2);
        assertThat(json(call(get("/organizations/" + org + "/issues/IMP-1"), null, owner)).get("title").asString())
                .as("a dry run takes no issue number").isEqualTo("A");
    }

    @RepeatedTest(3)
    void twoImportsOfTheSameFileAtOnceCreateEachIssueOnce() throws Exception {
        List<Map<String, Object>> items = IntStream.range(0, 20).mapToObj(i -> map("externalId", "x" + i, "title",
                "T" + i, "labels", List.of(Map.of("name", "L" + i % 3)))).toList();
        int clients = 4;
        CyclicBarrier start = new CyclicBarrier(clients);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        int created = 0;
        try {
            List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                calls.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return send(project, "CSV", false, items, owner);
                }));
            }
            for (Future<MockHttpServletResponse> call : calls) {
                MockHttpServletResponse response = call.get(30, TimeUnit.SECONDS);
                status(response, 200);
                created += json(response).get("created").asInt();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(created).isEqualTo(20);
        assertThat(issues(project)).isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_labels WHERE project_id = ?", Integer.class, project))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT max(number) FROM issues WHERE project_id = ?", Integer.class, project))
                .isEqualTo(20);
    }

    @Test
    void oneInvalidItemRefusesTheWholeBatchInTheDryRunToo() throws Exception {
        List<Map<String, Object>> invalid = List.of(
                map("externalId", "2", "title", "B", "status", "CLOSED"),
                map("externalId", "2", "title", "B", "priority", "URGENT"),
                map("externalId", "2", "title", "B", "createdAt", "2999-01-01T00:00:00Z"),
                map("externalId", "2", "title", "B", "createdAt", "-200000-01-01T00:00:00Z"),
                map("externalId", "2", "title", "B", "labels", List.of(Map.of("name", "x", "color", "red"))),
                map("externalId", "2", "title", "B", "labels", List.of(Map.of("name", "n".repeat(101)))),
                map("externalId", "2", "title", "B", "labels",
                        IntStream.range(0, 21).mapToObj(i -> Map.of("name", "l" + i)).toList()),
                map("externalId", "2", "title", " "),
                map("externalId", "2", "title", "t".repeat(256)),
                map("externalId", "2", "title", "nul\u0000"),
                map("externalId", "2", "title", "B", "description", "d".repeat(10_001)),
                map("externalId", "2", "title", "B", "description", "nul\u0000"),
                map("externalId", " ", "title", "B"),
                map("externalId", "a\nb", "title", "B"),
                map("externalId", "i".repeat(301), "title", "B"));
        String before = fingerprint();
        for (Map<String, Object> bad : invalid) {
            for (boolean dryRun : List.of(true, false)) {
                MockHttpServletResponse response = send(project, "CSV", dryRun,
                        List.of(map("externalId", "1", "title", "fine", "labels", List.of(Map.of("name", "new"))), bad),
                        owner);
                assertThat(response.getStatus()).as("%s: %s", bad, response.getContentAsString()).isEqualTo(400);
            }
        }
        assertError(call(post("/projects/" + project + "/issue-imports"),
                map("source", "CSV", "items", List.of(item("1", "A"))), owner), 400, "validation_failed");   // no dryRun
        // As a JSON escape: Java would replace half a surrogate pair with '?' before sending it.
        for (String field : List.of("externalId", "title", "description")) {
            Map<String, Object> item = item("1", "A");
            item.put(field, "HALF");
            MockHttpServletResponse response = mockMvc.perform(post("/projects/" + project + "/issue-imports")
                    .contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.AUTHORIZATION, owner.bearer)
                    .content(objectMapper.writeValueAsString(map("source", "CSV", "dryRun", false, "items", List.of(item)))
                            .replace("HALF", "half \\ud83d"))).andReturn().getResponse();
            assertThat(response.getStatus()).as("%s: %s", field, response.getContentAsString()).isEqualTo(400);
        }
        assertError(send(project, "JIRA", false, List.of(item("1", "A")), owner), 400, "invalid_request");
        assertError(send(project, "CSV", false, List.of(), owner), 400, "validation_failed");
        assertError(send(project, "CSV", false,
                IntStream.range(0, 101).mapToObj(i -> item("i" + i, "T")).toList(), owner), 400, "validation_failed");
        assertThat(fingerprint()).isEqualTo(before);
    }

    @Test
    void theLargestValidBatchFits() throws Exception {
        String emoji = "\ud83d\ude80".repeat(5_000);   // 10,000 UTF-16 units, 20 kB in UTF-8
        assertThat(imported(project, false, IntStream.range(0, 100).mapToObj(i -> map("externalId", i + "é".repeat(290),
                "title", "é".repeat(255), "description", emoji)).toList()).get("created").asInt()).isEqualTo(100);
    }

    @Test
    void aProjectNeverGetsMoreThan200LabelsFromImports() throws Exception {
        List<Map<String, Object>> full = labelled(0, 10);
        assertThat(imported(project, false, full).get("newLabels").size()).isEqualTo(200);

        for (boolean dryRun : List.of(true, false)) {
            assertError(send(project, "CSV", dryRun, labelled(10, 1), owner), 409, "label_limit_reached");
        }
        // Existing labels still work.
        assertThat(imported(project, false, List.of(map("externalId", "again", "title", "T", "labels",
                List.of(Map.of("name", "L0"))))).get("created").asInt()).isEqualTo(1);
        // A preview from an empty project counts the same way.
        assertError(send(project(org, "LIM", owner), "CSV", true, labelled(0, 11), owner), 409, "label_limit_reached");
    }

    @Test
    void importingAnExportBackIntoItsOwnProjectCopiesNothing() throws Exception {
        UUID issue = id(call(post("/issues"), Map.of("projectId", project, "title", "Original"), owner));
        List<Map<String, Object>> export = List.of(item(issue.toString(), "Original"));

        assertThat(json(send(project, "NEXUS", false, export, owner)).get("created").asInt()).isZero();
        UUID other = project(org, "CPY", owner);
        assertThat(json(send(other, "NEXUS", false, export, owner)).get("created").asInt()).isEqualTo(1);
        assertThat(json(send(other, "NEXUS", false, export, owner)).get("created").asInt()).isZero();
        for (String notAnId : List.of("1", "1-1-1-1-1", issue.toString().toUpperCase(java.util.Locale.ROOT).replace('0', 'A') + "x")) {
            assertError(send(project, "NEXUS", false, List.of(item(notAnId, "x")), owner), 400, "invalid_request");
        }
    }

    @Test
    void anotherTenantsIssueIdIsTreatedLikeAnUnknownOne() throws Exception {
        User stranger = user("stranger");
        UUID theirs = project(organization(stranger), "OTH", stranger);
        UUID secret = id(call(post("/issues"), Map.of("projectId", theirs, "title", "Secret"), stranger));

        JsonNode known = json(send(project, "NEXUS", true, List.of(item(secret.toString(), "x")), owner));
        JsonNode unknown = json(send(project, "NEXUS", true, List.of(item(UUID.randomUUID().toString(), "x")), owner));

        assertThat(known.get("created").asInt()).isEqualTo(1).isEqualTo(unknown.get("created").asInt());
        assertThat(known.get("alreadyImported")).isEqualTo(unknown.get("alreadyImported"));
    }

    @Test
    void onlyManagersImportAndOnlyIntoAnActiveProject() throws Exception {
        User stranger = user("stranger");
        organization(stranger);
        UUID shared = project(org, "SHR", owner, "ORGANIZATION");
        String before = fingerprint();
        for (boolean dryRun : List.of(true, false)) {
            for (String source : List.of("CSV", "WRONG")) {
                List<Map<String, Object>> items = List.of(item("1", "A"));
                MockHttpServletResponse theirs = send(project, source, dryRun, items, stranger);
                MockHttpServletResponse nowhere = send(UUID.randomUUID(), source, dryRun, items, stranger);
                assertError(theirs, 404, "project_not_found");
                assertThat(withoutTimestamp(theirs)).isEqualTo(withoutTimestamp(nowhere));
                assertError(send(project, source, dryRun, items, member), 404, "project_not_found");   // private
                assertError(send(shared, source, dryRun, items, member), 403, "forbidden");
            }
        }
        assertThat(fingerprint()).isEqualTo(before);

        status(call(post("/projects/" + project + "/archive"), null, owner), 200);
        assertError(send(project, "CSV", false, List.of(item("1", "A")), owner), 409, "project_archived");
        assertThat(issues(project)).isZero();
    }

    @Test
    void everyIssueIsAuditedWithoutItsTextAndNobodyIsNotified() throws Exception {
        status(call(post("/projects/" + project + "/members"), Map.of("email", member.email), owner), 201);
        imported(project, false, List.of(map("externalId", "SECRET-ID", "title", "SECRET title", "labels",
                List.of(Map.of("name", "SECRET label"))), item("2", "B")));
        outboxRelay.drainAll();

        assertThat(jdbc.queryForList("SELECT type FROM audit_events WHERE tenant_id = ? AND actor_id = ? "
                + "AND (type = 'ISSUE_IMPORTED' OR type = 'LABEL_CREATED') ORDER BY type", String.class, org, owner.id))
                .containsExactly("ISSUE_IMPORTED", "ISSUE_IMPORTED", "LABEL_CREATED");
        assertThat(String.join("", jdbc.queryForList("SELECT metadata::text FROM audit_events WHERE tenant_id = ?",
                String.class, org))).doesNotContain("SECRET").contains("\"source\": \"CSV\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE project_id = ?", Integer.class, project))
                .isZero();
        List<String> payloads = jdbc.queryForList("SELECT payload::text FROM outbox_events "
                + "WHERE event_type = 'IssueImported' AND tenant_id = ?", String.class, org);
        assertThat(payloads).hasSize(2).noneMatch(payload -> payload.contains("SECRET"));
        // Control: the member IS notified about an issue someone creates.
        status(call(post("/issues"), Map.of("projectId", project, "title", "T"), owner), 201);
        outboxRelay.drainAll();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE project_id = ?", Integer.class, project))
                .isEqualTo(1);
    }

    // --- repository link

    @Test
    void managersLinkReplaceAndRemoveTheRepository() throws Exception {
        assertThat(json(call(get("/projects/" + project), null, owner)).get("repositoryUrl").isNull()).isTrue();

        MockHttpServletResponse linked = link(project, "git@github.com:SECRET/name.git", owner);
        status(linked, 200);
        assertThat(json(linked).get("repositoryUrl").asString()).isEqualTo("https://github.com/SECRET/name");
        status(link(project, "https://github.com/SECRET/name", owner), 200);   // the same: nothing to audit
        assertThat(json(call(get("/projects/" + project), null, owner)).get("repositoryUrl").asString())
                .isEqualTo("https://github.com/SECRET/name");
        assertError(link(project, "https://github.com/a/b;id", owner), 400, "invalid_request");
        assertThat(link(project, "https://user:tok3n@github.com/a/b", owner).getContentAsString()).doesNotContain("tok3n");
        status(link(project, "  ", owner), 200);
        assertThat(json(call(get("/projects/" + project), null, owner)).get("repositoryUrl").isNull()).isTrue();

        assertThat(jdbc.queryForList("SELECT metadata->>'linked' FROM audit_events WHERE tenant_id = ? "
                + "AND type = 'PROJECT_REPOSITORY_CHANGED' ORDER BY occurred_at, id", String.class, org))
                .containsExactly("true", "false");
        assertThat(String.join("", jdbc.queryForList("SELECT metadata::text FROM audit_events WHERE tenant_id = ?",
                String.class, org))).doesNotContain("SECRET");
    }

    @Test
    void onlyManagersLinkARepositoryAndOnlyOnAnActiveProject() throws Exception {
        User stranger = user("stranger");
        organization(stranger);
        UUID shared = project(org, "SHR", owner, "ORGANIZATION");
        for (String url : List.of("https://github.com/a/b", "not a url")) {
            MockHttpServletResponse theirs = link(project, url, stranger);
            assertError(theirs, 404, "project_not_found");
            assertThat(withoutTimestamp(theirs)).isEqualTo(withoutTimestamp(link(UUID.randomUUID(), url, stranger)));
            assertError(link(shared, url, member), 403, "forbidden");
        }
        status(call(post("/projects/" + project + "/archive"), null, owner), 200);
        assertError(link(project, "https://github.com/a/b", owner), 409, "project_archived");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM projects WHERE organization_id = ? "
                + "AND repository_url IS NOT NULL", Integer.class, org)).isZero();
    }

    // --- helpers

    private static Map<String, Object> item(String externalId, String title) {
        return map("externalId", externalId, "title", title);
    }

    /** {@code count} items with 20 new labels each, none shared. */
    private static List<Map<String, Object>> labelled(int from, int count) {
        return IntStream.range(from, from + count).mapToObj(i -> map("externalId", "lab" + i, "title", "T", "labels",
                IntStream.range(0, 20).mapToObj(j -> Map.of("name", "L" + (i * 20 + j))).toList())).toList();
    }

    private JsonNode imported(UUID projectId, boolean dryRun, List<Map<String, Object>> items) throws Exception {
        MockHttpServletResponse response = send(projectId, "CSV", dryRun, items, owner);
        status(response, 200);
        return json(response);
    }

    private MockHttpServletResponse send(UUID projectId, String source, boolean dryRun, List<Map<String, Object>> items,
                                         User by) throws Exception {
        return call(post("/projects/" + projectId + "/issue-imports"),
                map("source", source, "dryRun", dryRun, "items", items), by);
    }

    private MockHttpServletResponse link(UUID projectId, String url, User by) throws Exception {
        return call(put("/projects/" + projectId + "/repository"), map("url", url), by);
    }

    private int issues(UUID projectId) {
        return jdbc.queryForObject("SELECT count(*) FROM issues WHERE project_id = ?", Integer.class, projectId);
    }

    private String fingerprint() {
        return List.of("projects", "issues", "issue_labels", "issue_label_assignments", "issue_import_refs",
                "audit_events", "outbox_events").stream().map(table -> table + "=" + jdbc.queryForObject(
                        "SELECT count(*) || ':' || COALESCE(sum(hashtextextended(t::text, 0) % 1000000007), 0) FROM "
                                + table + " t", String.class)).toList().toString();
    }

    private UUID organization(User by) throws Exception {
        return id(call(post("/organizations"), Map.of("name", "I", "slug", "i-" + suffix()), by));
    }

    private UUID project(UUID organization, String key, User by) throws Exception {
        return project(organization, key, by, "PRIVATE");
    }

    private UUID project(UUID organization, String key, User by, String visibility) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", organization, "name", key, "key", key,
                "visibility", visibility), by));
    }

    private record User(UUID id, String email, String bearer) {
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
