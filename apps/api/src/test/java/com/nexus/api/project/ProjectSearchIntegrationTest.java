package com.nexus.api.project;

import static org.assertj.core.api.Assertions.assertThat;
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

/** ADR-075: searching an organization's projects by name or key. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ProjectSearchIntegrationTest extends AbstractPostgresIntegrationTest {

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
    void findsByNameOrKeyIgnoringCaseAndAccents() throws Exception {
        project(org, "Notificações", "NOTIF", "ORGANIZATION", owner);
        project(org, "Gestão de acessos", "IAM", "ORGANIZATION", owner);
        for (String q : List.of("notificacoes", "NOTIFICAÇÕES", "ificaç", " notif ", "NotIf", "notificac\u0327o\u0303es")) {
            assertThat(keys(q, false, owner)).as(q).containsExactly("NOTIF");
        }
        assertThat(keys("iam", false, owner)).containsExactly("IAM");
        assertThat(keys("e", false, owner)).containsExactly("IAM", "NOTIF");   // newest first
        assertThat(keys("  ", false, owner)).hasSize(2);
        assertThat(keys("nothing", false, owner)).isEmpty();
    }

    @Test
    void searchCharactersHaveNoSpecialMeaning() throws Exception {
        project(org, "100% done_now!", "PCT", "ORGANIZATION", owner);
        project(org, "Back\\slash 'quote'", "BSL", "ORGANIZATION", owner);
        project(org, "Plain", "PLN", "ORGANIZATION", owner);
        for (String q : List.of("%", "_", "!", "100% done_now!")) {
            assertThat(keys(q, false, owner)).as(q).containsExactly("PCT");
        }
        for (String q : List.of("\\", "'quote'")) {
            assertThat(keys(q, false, owner)).as(q).containsExactly("BSL");
        }
    }

    @Test
    void neverFindsAProjectTheCallerCannotSee() throws Exception {
        UUID secret = project(org, "Secret shop", "SEC", "PRIVATE", owner);
        project(org, "Open shop", "OPN", "ORGANIZATION", owner);
        project(organization(member), "Other shop", "OTH", "ORGANIZATION", member);

        assertThat(keys("shop", false, owner)).containsExactly("OPN", "SEC");
        assertThat(keys("shop", false, member)).containsExactly("OPN");
        assertThat(keys("sec", false, member)).isEmpty();   // by key too
        status(call(post("/projects/" + secret + "/members"), Map.of("email", member.email), owner), 201);
        assertThat(keys("sec", false, member)).containsExactly("SEC");

        User stranger = user("stranger");
        organization(stranger);
        for (String q : List.of("shop", "x".repeat(101))) {   // access first, even with a bad q
            MockHttpServletResponse theirs = search(org, q, stranger);
            assertError(theirs, 404, "organization_not_found");
            assertThat(withoutTimestamp(theirs)).isEqualTo(withoutTimestamp(search(UUID.randomUUID(), q, stranger)));
        }
    }

    @Test
    void searchesActiveOrArchivedProjectsAndPagesWithTheSameText() throws Exception {
        UUID old = project(org, "Shop old", "OLD", "ORGANIZATION", owner);
        for (int i = 0; i < 3; i++) {
            project(org, "Shop " + i, "SH" + i, "ORGANIZATION", owner);
            project(org, "Noise " + i, "NO" + i, "ORGANIZATION", owner);
        }
        status(call(post("/projects/" + old + "/archive"), null, owner), 200);
        assertThat(keys("shop", true, owner)).containsExactly("OLD");

        JsonNode first = json(call(get("/organizations/" + org + "/projects").param("q", "shop").param("limit", "2"),
                null, owner));
        assertThat(keysOf(first)).containsExactly("SH2", "SH1");
        String cursor = first.get("nextCursor").asString();
        JsonNode second = json(call(get("/organizations/" + org + "/projects").param("q", "shop").param("limit", "2")
                .param("cursor", cursor), null, owner));
        assertThat(keysOf(second)).containsExactly("SH0");
        assertThat(second.get("nextCursor").isNull()).isTrue();
        assertError(call(get("/organizations/" + org + "/projects").param("q", "noise").param("cursor", cursor), null,
                owner), 400, "invalid_cursor");
    }

    @Test
    void refusesTextItCannotSearch() throws Exception {
        assertThat(search(org, "x".repeat(100), owner).getStatus()).isEqualTo(200);
        assertError(search(org, "x".repeat(101), owner), 400, "invalid_request");
        assertError(search(org, "a\0b", owner), 400, "invalid_request");
    }

    private MockHttpServletResponse search(UUID organization, String q, User by) throws Exception {
        return call(get("/organizations/" + organization + "/projects").param("q", q), null, by);
    }

    private List<String> keys(String q, boolean archived, User by) throws Exception {
        MockHttpServletResponse response = call(get("/organizations/" + org + "/projects").param("q", q)
                .param("archived", String.valueOf(archived)), null, by);
        status(response, 200);
        return keysOf(json(response));
    }

    private static List<String> keysOf(JsonNode page) {
        List<String> keys = new ArrayList<>();
        page.get("items").forEach(project -> keys.add(project.get("key").asString()));
        return keys;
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
