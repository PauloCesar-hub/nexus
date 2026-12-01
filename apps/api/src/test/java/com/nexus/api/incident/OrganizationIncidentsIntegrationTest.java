package com.nexus.api.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ADR-075: every incident in the projects the caller can see, and nothing about the others. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class OrganizationIncidentsIntegrationTest extends AbstractPostgresIntegrationTest {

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
    void anOrganization() throws Exception {
        owner = user("owner");
        member = user("member");
        org = organization(owner);
        status(call(post("/organizations/" + org + "/members"), Map.of("email", member.email, "role", "MEMBER"), owner), 201);
    }

    @Test
    void pagesThroughSeveralProjectsNewestFirstWithoutGapsOrRepeats() throws Exception {
        UUID a = project(org, "Alpha", "ALP", "ORGANIZATION", owner);
        UUID b = project(org, "Beta", "BET", "ORGANIZATION", owner);
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            expected.addFirst(incident(i % 2 == 0 ? a : b, "I" + i).toString());
        }
        // Equal times: the id decides, and a page boundary must not lose one.
        jdbc.update("UPDATE incidents SET opened_at = date_trunc('day', now()) WHERE organization_id = ?", org);
        expected = jdbc.queryForList("SELECT id::text FROM incidents WHERE organization_id = ? ORDER BY id DESC",
                String.class, org);

        List<String> seen = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = list(org, false, 3, cursor, member);
            assertThat(page.get("items").size()).isLessThanOrEqualTo(3);
            page.get("items").forEach(item -> seen.add(item.get("id").asString()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);

        assertThat(seen).containsExactlyElementsOf(expected);
        JsonNode item = list(org, false, 1, null, member).get("items").get(0);
        assertThat(item.get("projectName").asString()).isIn("Alpha", "Beta");
        assertThat(item.get("key").asString()).startsWith("INCIDENT-");
    }

    @Test
    void coversOnlyVisibleActiveProjectsAlsoInTheMiddleOfAListing() throws Exception {
        UUID open = project(org, "Open", "OPN", "ORGANIZATION", owner);
        UUID secret = project(org, "Secret", "SEC", "PRIVATE", owner);
        incident(secret, "secret 1");
        incident(open, "open 1");
        incident(secret, "secret 2");
        UUID other = organization(member);
        incident(project(other, "Other", "OTH", "ORGANIZATION", member), "other", member);

        assertThat(titles(list(org, false, 20, null, owner))).containsExactly("secret 2", "open 1", "secret 1");
        assertThat(titles(list(org, false, 20, null, member))).containsExactly("open 1");
        assertThat(titles(list(other, false, 20, null, member))).containsExactly("other");

        status(call(post("/projects/" + secret + "/members"), Map.of("email", member.email), owner), 201);
        JsonNode first = list(org, false, 1, null, member);
        assertThat(titles(first)).containsExactly("secret 2");
        status(call(delete("/projects/" + secret + "/members/" + member.id), null, owner), 204);
        JsonNode rest = list(org, false, 20, first.get("nextCursor").asString(), member);
        assertThat(titles(rest)).as("the cursor keeps no access").containsExactly("open 1");
        assertThat(rest.get("nextCursor").isNull()).isTrue();

        status(call(post("/projects/" + open + "/archive"), null, owner), 200);
        JsonNode none = list(org, false, 20, null, member);
        assertThat(titles(none)).isEmpty();
        assertThat(none.get("nextCursor").isNull()).isTrue();
        assertThat(none.get("complete").asBoolean()).isTrue();
    }

    @Test
    void filtersUnresolvedAndTheCursorBelongsToItsFilterAndCaller() throws Exception {
        UUID project = project(org, "P", "PRJ", "ORGANIZATION", owner);
        UUID done = incident(project, "done");
        incident(project, "open 1");
        incident(project, "open 2");
        status(call(post("/projects/" + project + "/incidents/" + done + "/status"),
                Map.of("status", "RESOLVED", "expectedVersion", 0), owner), 200);

        assertThat(titles(list(org, true, 20, null, member))).containsExactly("open 2", "open 1");
        assertThat(titles(list(org, false, 20, null, member))).hasSize(3);
        String cursor = list(org, true, 1, null, member).get("nextCursor").asString();
        assertThat(titles(list(org, true, 20, cursor, member))).containsExactly("open 1");
        assertError(request(org, false, 20, cursor, member), 400, "invalid_cursor");
        assertError(request(org, true, 20, cursor, owner), 400, "invalid_cursor");
    }

    @Test
    void saysWhenTheOrganizationHasMoreProjectsThanTheListCovers() throws Exception {
        jdbc.update("INSERT INTO projects (organization_id, name, key, visibility, created_at, updated_at) "
                + "SELECT ?, 'p', 'P' || g, 'ORGANIZATION', now(), now() FROM generate_series(1, 200) g", org);
        assertThat(list(org, false, 20, null, member).get("complete").asBoolean()).isTrue();
        project(org, "One more", "MORE", "ORGANIZATION", owner);
        assertThat(list(org, false, 20, null, member).get("complete").asBoolean()).isFalse();
    }

    @Test
    void anOutsiderGetsTheSameAnswerAsForAnOrganizationThatDoesNotExist() throws Exception {
        User stranger = user("stranger");
        organization(stranger);
        for (String cursor : new String[] {null, "not-a-cursor"}) {   // access first
            MockHttpServletResponse theirs = request(org, true, 20, cursor, stranger);
            assertError(theirs, 404, "organization_not_found");
            assertThat(withoutTimestamp(theirs))
                    .isEqualTo(withoutTimestamp(request(UUID.randomUUID(), true, 20, cursor, stranger)));
        }
    }

    private UUID incident(UUID project, String title) throws Exception {
        return incident(project, title, owner);
    }

    private UUID incident(UUID project, String title, User by) throws Exception {
        return id(call(post("/projects/" + project + "/incidents"), Map.of("title", title), by));
    }

    private MockHttpServletResponse request(UUID organization, boolean unresolvedOnly, int limit, String cursor, User by)
            throws Exception {
        MockHttpServletRequestBuilder request = get("/organizations/" + organization + "/incidents")
                .param("unresolvedOnly", String.valueOf(unresolvedOnly)).param("limit", String.valueOf(limit));
        return call(cursor == null ? request : request.param("cursor", cursor), null, by);
    }

    private JsonNode list(UUID organization, boolean unresolvedOnly, int limit, String cursor, User by) throws Exception {
        MockHttpServletResponse response = request(organization, unresolvedOnly, limit, cursor, by);
        status(response, 200);
        return json(response);
    }

    private static List<String> titles(JsonNode page) {
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
    }

    private UUID organization(User by) throws Exception {
        return id(call(post("/organizations"), Map.of("name", "O", "slug", "o-" + suffix()), by));
    }

    private UUID project(UUID organization, String name, String key, String visibility, User by) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", organization, "name", name, "key", key,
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
