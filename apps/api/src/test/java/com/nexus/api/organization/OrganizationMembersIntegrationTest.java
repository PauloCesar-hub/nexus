package com.nexus.api.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.2 / ADR-013: member management rules, end to end. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class OrganizationMembersIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private User owner;
    private UUID org;

    @BeforeEach
    void setUp() throws Exception {
        owner = user("owner");
        org = id(call(post("/organizations"), Map.of("name", "M", "slug", "m-" + suffix()), owner), 201);
    }

    @Test
    void ownerAddsAMemberWhoThenAppearsInTheListWithNameAndRole() throws Exception {
        User alice = user("alice");

        MockHttpServletResponse added = add(owner, alice, "member");
        assertThat(added.getStatus()).isEqualTo(201);
        assertThat(json(added).get("role").asString()).isEqualTo("MEMBER");

        JsonNode members = json(call(get("/organizations/" + org + "/members"), null, alice)).get("items");
        assertThat(members).hasSize(2);
        assertThat(members.get(1).get("email").asString()).isEqualTo(alice.email);
        assertThat(members.get(1).get("displayName").asString()).isEqualTo("alice");
        assertThat(members.get(1).get("role").asString()).isEqualTo("MEMBER");
        assertThat(members.get(0).get("role").asString()).isEqualTo("OWNER");
    }

    @Test
    void memberCanReadButNotManage() throws Exception {
        User alice = member("alice", "MEMBER");
        User bob = user("bob");

        assertThat(call(get("/organizations/" + org + "/members"), null, alice).getStatus()).isEqualTo(200);
        assertForbidden(add(alice, bob, "MEMBER"));
        assertForbidden(changeRole(alice, owner, "MEMBER"));
        assertForbidden(remove(alice, owner));
    }

    @Test
    void adminManagesMembersAndAdminsButNeverOwners() throws Exception {
        User admin = member("admin", "ADMIN");
        User carol = user("carol");

        assertThat(add(admin, carol, "ADMIN").getStatus()).isEqualTo(201);
        assertThat(changeRole(admin, carol, "MEMBER").getStatus()).isEqualTo(200);
        assertForbidden(changeRole(admin, carol, "OWNER"));     // granting OWNER
        assertForbidden(changeRole(admin, owner, "ADMIN"));     // demoting an OWNER
        assertForbidden(remove(admin, owner));                  // removing an OWNER
        assertForbidden(add(admin, user("dave"), "OWNER"));     // adding as OWNER
        assertThat(remove(admin, carol).getStatus()).isEqualTo(204);
        assertThat(roleInDb(carol)).isNull();
    }

    @Test
    void theOnlyOwnerCanNeitherLeaveNorBeDemoted() throws Exception {
        assertError(remove(owner, owner), 409, "last_owner");
        assertError(changeRole(owner, owner, "ADMIN"), 409, "last_owner");
        assertThat(roleInDb(owner)).isEqualTo("OWNER");
    }

    @Test
    void withASecondOwnerTheFirstCanLeave() throws Exception {
        User second = user("second");
        assertThat(add(owner, second, "OWNER").getStatus()).isEqualTo(201);

        assertThat(remove(owner, owner).getStatus()).isEqualTo(204);
        // and the one who left lost access: same 404 as a stranger
        assertThat(call(get("/organizations/" + org), null, owner).getStatus()).isEqualTo(404);
    }

    @Test
    void anyMemberMayLeave() throws Exception {
        User alice = member("alice", "MEMBER");
        assertThat(remove(alice, alice).getStatus()).isEqualTo(204);
        assertThat(roleInDb(alice)).isNull();
    }

    @Test
    void errorsForUnknownUserDuplicateMemberAndNonMemberTarget() throws Exception {
        User alice = member("alice", "MEMBER");

        assertError(call(post("/organizations/" + org + "/members"),
                Map.of("email", "nobody-" + suffix() + "@example.com", "role", "MEMBER"), owner), 404, "user_not_found");
        assertError(add(owner, alice, "MEMBER"), 409, "already_member");
        assertError(changeRole(owner, user("stranger"), "ADMIN"), 404, "member_not_found");
        assertError(call(post("/organizations/" + org + "/members"),
                Map.of("email", alice.email, "role", "SUPERUSER"), owner), 400, "invalid_request");
    }

    @Test
    void strangersGetTheSame404AsForANonexistentOrganization() throws Exception {
        User stranger = user("stranger");
        User alice = member("alice", "MEMBER");

        for (var request : List.<java.util.function.Function<UUID, MockHttpServletRequestBuilder>>of(
                o -> get("/organizations/" + o + "/members"),
                o -> delete("/organizations/" + o + "/members/" + alice.id))) {
            MockHttpServletResponse real = call(request.apply(org), null, stranger);
            MockHttpServletResponse fake = call(request.apply(UUID.randomUUID()), null, stranger);
            assertThat(real.getStatus()).isEqualTo(404);
            assertThat(withoutTimestamp(real)).isEqualTo(withoutTimestamp(fake));
        }
        assertThat(roleInDb(alice)).isEqualTo("MEMBER");
    }

    @Test
    void listingMembersIsPaginatedAndHasNoNPlusOne() throws Exception {
        for (int i = 0; i < 12; i++) {
            member("m" + i, "MEMBER");
        }
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        // Warm the access caches first (ADR-033/034): both measurements must run in the same
        // state, or the first one also pays the cache loads and the comparison means nothing.
        call(get("/organizations/" + org + "/members?limit=1"), null, owner);

        stats.clear();
        call(get("/organizations/" + org + "/members?limit=3"), null, owner);
        long small = stats.getPrepareStatementCount();
        stats.clear();
        JsonNode all = json(call(get("/organizations/" + org + "/members?limit=13"), null, owner));
        long large = stats.getPrepareStatementCount();

        assertThat(all.get("items")).hasSize(13);
        assertThat(large).as("statements for 3 vs 13 members").isEqualTo(small);
    }

    // --- helpers

    private record User(UUID id, String email, String bearer) {
    }

    private User member(String name, String role) throws Exception {
        User u = user(name);
        assertThat(add(owner, u, role).getStatus()).isEqualTo(201);
        return u;
    }

    private MockHttpServletResponse add(User by, User who, String role) throws Exception {
        return call(post("/organizations/" + org + "/members"), Map.of("email", who.email, "role", role), by);
    }

    private MockHttpServletResponse changeRole(User by, User who, String role) throws Exception {
        return call(patch("/organizations/" + org + "/members/" + who.id), Map.of("role", role), by);
    }

    private MockHttpServletResponse remove(User by, User who) throws Exception {
        return call(delete("/organizations/" + org + "/members/" + who.id), null, by);
    }

    private String roleInDb(User u) {
        List<String> roles = jdbc.queryForList("SELECT r.name FROM organization_members m JOIN roles r ON r.id = m.role_id "
                + "WHERE m.organization_id = ? AND m.user_id = ?", String.class, org, u.id);
        return roles.isEmpty() ? null : roles.get(0);
    }

    private void assertForbidden(MockHttpServletResponse response) throws Exception {
        assertError(response, 403, "forbidden");
    }

    private void assertError(MockHttpServletResponse response, int status, String error) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        assertThat(json(response).get("error").asString()).isEqualTo(error);
    }

    private User user(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        UUID id = id(call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", name),
                null), 201);
        String login = call(post("/auth/login"), Map.of("email", email, "password", "s3cret1234"), null)
                .getContentAsString();
        return new User(id, email, "Bearer " + objectMapper.readTree(login).get("accessToken").asString());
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

    private UUID id(MockHttpServletResponse response, int expectedStatus) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expectedStatus);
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
