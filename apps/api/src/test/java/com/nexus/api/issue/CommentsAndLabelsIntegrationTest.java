package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.5 / ADR-016: comments and labels. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class CommentsAndLabelsIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private User owner;
    private User alice;
    private User bob;
    private UUID org;
    private UUID project;
    private UUID issue;

    @BeforeEach
    void setUp() throws Exception {
        owner = user("owner");
        org = id(call(post("/organizations"), Map.of("name", "C", "slug", "c-" + suffix()), owner));
        alice = member("alice");
        bob = member("bob");
        project = id(call(post("/projects"),
                Map.of("organizationId", org, "name", "P", "key", "CMT", "visibility", "ORGANIZATION"), owner));
        issue = id(call(post("/issues"), Map.of("projectId", project, "title", "I"), owner));
    }

    // --- comments

    @Test
    void membersCommentAndListWithAuthorNamesOldestFirstPaginated() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(comment(i % 2 == 0 ? alice : bob, "c" + i));
        }
        List<UUID> walked = new ArrayList<>();
        JsonNode page = json(call(get("/issues/" + issue + "/comments?limit=2"), null, alice));
        walked.addAll(idsOf(page));
        while (!page.get("nextCursor").isNull()) {
            page = json(call(get("/issues/" + issue + "/comments?limit=2&cursor=" + page.get("nextCursor").asString()),
                    null, alice));
            walked.addAll(idsOf(page));
        }
        assertThat(walked).isEqualTo(ids);
        JsonNode first = json(call(get("/issues/" + issue + "/comments?limit=1"), null, bob)).get("items").get(0);
        assertThat(first.get("authorName").asString()).isEqualTo("alice");
        assertThat(first.get("body").asString()).isEqualTo("c0");
    }

    @Test
    void bodyIsStoredAndReturnedVerbatimAsPlainText() throws Exception {
        String html = "<script>alert('x')</script> & <b>bold</b>";
        comment(alice, html);
        JsonNode stored = json(call(get("/issues/" + issue + "/comments"), null, alice)).get("items").get(0);
        assertThat(stored.get("body").asString()).isEqualTo(html);   // no sanitising, no rendering: clients escape
    }

    @Test
    void onlyTheAuthorEditsAndEditsAreVersionChecked() throws Exception {
        UUID c = comment(alice, "first");

        assertError(call(patch("/issues/" + issue + "/comments/" + c), Map.of("body", "hijack", "expectedVersion", 0), bob),
                403, "forbidden");
        assertError(call(patch("/issues/" + issue + "/comments/" + c), Map.of("body", "hijack", "expectedVersion", 0), owner),
                403, "forbidden");   // managers moderate by deleting, never by rewriting someone's words

        assertThat(json(call(patch("/issues/" + issue + "/comments/" + c), Map.of("body", "second", "expectedVersion", 0),
                alice)).get("version").asLong()).isEqualTo(1);
        MockHttpServletResponse stale = call(patch("/issues/" + issue + "/comments/" + c),
                Map.of("body", "third", "expectedVersion", 0), alice);
        assertError(stale, 409, "version_conflict");
        assertThat(json(stale).get("currentVersion").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT body FROM issue_comments WHERE id = ?", String.class, c)).isEqualTo("second");
    }

    @Test
    void authorOrProjectManagerDeletesOthersCannot() throws Exception {
        UUID byAlice = comment(alice, "a");
        UUID another = comment(alice, "b");

        assertError(call(delete("/issues/" + issue + "/comments/" + byAlice), null, bob), 403, "forbidden");
        assertThat(call(delete("/issues/" + issue + "/comments/" + byAlice), null, alice).getStatus()).isEqualTo(204);
        assertThat(call(delete("/issues/" + issue + "/comments/" + another), null, owner).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_comments WHERE issue_id = ?", Integer.class, issue))
                .isZero();
    }

    @Test
    void commentValidationAndScoping() throws Exception {
        assertError(call(post("/issues/" + issue + "/comments"), Map.of("body", "   "), alice), 400, null);
        assertError(call(post("/issues/" + issue + "/comments"), Map.of("body", "x".repeat(10_001)), alice), 400,
                "invalid_request");

        UUID otherIssue = id(call(post("/issues"), Map.of("projectId", project, "title", "other"), owner));
        UUID c = comment(alice, "on the first issue");
        assertError(call(delete("/issues/" + otherIssue + "/comments/" + c), null, alice), 404, "comment_not_found");
    }

    @Test
    void privateProjectCommentsAreInvisibleToNonMembers() throws Exception {
        UUID secret = id(call(post("/projects"), Map.of("organizationId", org, "name", "S", "key", "SEC"), owner));
        UUID hidden = id(call(post("/issues"), Map.of("projectId", secret, "title", "h"), owner));
        assertThat(call(get("/issues/" + hidden + "/comments"), null, alice).getStatus()).isEqualTo(404);
        assertThat(call(post("/issues/" + hidden + "/comments"), Map.of("body", "x"), alice).getStatus()).isEqualTo(404);
    }

    // --- labels

    @Test
    void managersCurateLabelsCaseInsensitivelyUniqueWithNormalisedColours() throws Exception {
        JsonNode bug = json(call(post("/projects/" + project + "/labels"), Map.of("name", "Bug", "color", "#d73a4a"), owner));
        assertThat(bug.get("color").asString()).isEqualTo("#D73A4A");

        assertError(call(post("/projects/" + project + "/labels"), Map.of("name", "  bug "), owner), 409, "label_name_taken");
        assertError(call(post("/projects/" + project + "/labels"), Map.of("name", "X", "color", "red"), owner), 400,
                "invalid_request");
        assertError(call(post("/projects/" + project + "/labels"), Map.of("name", "Mine"), alice), 403, "forbidden");

        UUID id = UUID.fromString(bug.get("id").asString());
        JsonNode renamed = json(call(patch("/projects/" + project + "/labels/" + id), Map.of("name", "Defect"), owner));
        assertThat(renamed.get("name").asString()).isEqualTo("Defect");
        assertThat(renamed.get("color").asString()).isEqualTo("#D73A4A");
    }

    @Test
    void anyoneWhoSeesTheIssueAppliesLabelsIdempotentlyAndResponsesShowThem() throws Exception {
        UUID bug = label("Bug");
        UUID ui = label("UI");

        assertThat(call(post("/issues/" + issue + "/labels/" + bug), null, alice).getStatus()).isEqualTo(204);
        assertThat(call(post("/issues/" + issue + "/labels/" + bug), null, bob).getStatus()).isEqualTo(204);   // again
        assertThat(call(post("/issues/" + issue + "/labels/" + ui), null, bob).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_label_assignments WHERE issue_id = ?", Integer.class,
                issue)).isEqualTo(2);

        JsonNode one = json(call(get("/issues/" + issue), null, alice));
        assertThat(one.get("labels").findValuesAsString("name")).containsExactly("Bug", "UI");
        JsonNode listed = json(call(get("/projects/" + project + "/issues"), null, alice)).get("items").get(0);
        assertThat(listed.get("labels").findValuesAsString("name")).containsExactly("Bug", "UI");

        assertThat(call(delete("/issues/" + issue + "/labels/" + bug), null, alice).getStatus()).isEqualTo(204);
        assertThat(call(delete("/issues/" + issue + "/labels/" + bug), null, alice).getStatus()).isEqualTo(204);   // again
        assertThat(json(call(get("/issues/" + issue), null, alice)).get("labels").findValuesAsString("name"))
                .containsExactly("UI");
    }

    @Test
    void labelOfAnotherProjectIsNotFoundAndDeletingALabelUnlabelsIssues() throws Exception {
        UUID otherProject = id(call(post("/projects"),
                Map.of("organizationId", org, "name", "O", "key", "OTH", "visibility", "ORGANIZATION"), owner));
        UUID foreign = id(call(post("/projects/" + otherProject + "/labels"), Map.of("name", "Foreign"), owner));
        assertError(call(post("/issues/" + issue + "/labels/" + foreign), null, alice), 404, "label_not_found");

        UUID bug = label("Bug");
        call(post("/issues/" + issue + "/labels/" + bug), null, alice);
        assertThat(call(delete("/projects/" + project + "/labels/" + bug), null, owner).getStatus()).isEqualTo(204);
        assertThat(json(call(get("/issues/" + issue), null, alice)).get("labels")).isEmpty();
    }

    @Test
    void listingIssuesWithLabelsHasNoNPlusOne() throws Exception {
        UUID bug = label("Bug");
        for (int i = 0; i < 14; i++) {
            UUID each = id(call(post("/issues"), Map.of("projectId", project, "title", "n" + i), owner));
            call(post("/issues/" + each + "/labels/" + bug), null, owner);
        }
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        // Warm the access caches first (ADR-033/034): both measurements must run in the same
        // state, or the first one also pays the cache loads and the comparison means nothing.
        call(get("/projects/" + project + "/issues?limit=1"), null, owner);
        stats.clear();
        call(get("/projects/" + project + "/issues?limit=3"), null, owner);
        long small = stats.getPrepareStatementCount();
        stats.clear();
        call(get("/projects/" + project + "/issues?limit=15"), null, owner);
        long large = stats.getPrepareStatementCount();
        assertThat(large).as("statements for 3 vs 15 labelled issues").isEqualTo(small);
    }

    // --- helpers

    private record User(UUID id, String email, String bearer) {
    }

    private UUID comment(User by, String body) throws Exception {
        return id(call(post("/issues/" + issue + "/comments"), Map.of("body", body), by));
    }

    private UUID label(String name) throws Exception {
        return id(call(post("/projects/" + project + "/labels"), Map.of("name", name), owner));
    }

    private User member(String name) throws Exception {
        User u = user(name);
        assertThat(call(post("/organizations/" + org + "/members"), Map.of("email", u.email, "role", "MEMBER"), owner)
                .getStatus()).isEqualTo(201);
        return u;
    }

    private static List<UUID> idsOf(JsonNode page) {
        List<UUID> ids = new ArrayList<>();
        page.get("items").forEach(n -> ids.add(UUID.fromString(n.get("id").asString())));
        return ids;
    }

    private static MockHttpServletRequestBuilder get(String url) {
        return MockMvcRequestBuilders.get(url);
    }

    private void assertError(MockHttpServletResponse r, int status, String error) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        if (error != null) {
            assertThat(json(r).get("error").asString()).isEqualTo(error);
        }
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
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return UUID.fromString(json(response).get("id").asString());
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
