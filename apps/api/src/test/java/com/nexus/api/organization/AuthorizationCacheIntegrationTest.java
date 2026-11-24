package com.nexus.api.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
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
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 6.4 / ADR-034: cached memberships vs revocation - what is immediate and what the worst case is. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AuthorizationCacheIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private String owner;
    private String member;
    private String memberEmail;
    private UUID memberId;
    private String org;
    private String project;
    private String issue;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("o-" + UUID.randomUUID() + "@example.com");
        memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        memberId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, memberEmail);
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "a-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "ADMIN"), owner));
        project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "AZC",
                "visibility", "ORGANIZATION"), owner));
        issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
        warm();
    }

    @Test
    void removingAMemberRevokesTheirReadsImmediately() throws Exception {
        ok(call(delete("/organizations/" + org + "/members/" + memberId), null, owner));
        assertThat(call(get("/issues/" + issue), null, member).getStatus()).isEqualTo(404);
    }

    @Test
    void aDemotionIsEnforcedImmediatelyEvenOnPermissionCheckedReads() throws Exception {
        assertThat(call(get("/organizations/" + org + "/audit-events"), null, member).getStatus())
                .as("ADMIN holds audit.read").isEqualTo(200);
        ok(call(patch("/organizations/" + org + "/members/" + memberId), Map.of("role", "MEMBER"), owner));
        assertThat(call(get("/organizations/" + org + "/audit-events"), null, member).getStatus())
                .as("MEMBER does not, from the very next request").isEqualTo(403);
    }

    @Test
    void joiningReplacesACachedNotAMemberImmediately() throws Exception {
        String outsiderEmail = "x-" + UUID.randomUUID() + "@example.com";
        String outsider = login(outsiderEmail);
        assertThat(call(get("/issues/" + issue), null, outsider).getStatus()).isEqualTo(404);   // "not a member" cached
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", outsiderEmail, "role", "MEMBER"), owner));
        assertThat(call(get("/issues/" + issue), null, outsider).getStatus()).isEqualTo(200);
    }

    @Test
    void ifAnInvalidationIsLostReadsMayLagButWritesNeverDo() throws Exception {
        // Simulates a lost invalidation (e.g. a missed cross-instance broadcast): the row disappears
        // behind the cache's back. Reads may keep answering from the cache - for at most its 10 s TTL...
        jdbc.update("DELETE FROM organization_members WHERE organization_id = ?::uuid AND user_id = ?", org, memberId);
        assertThat(call(get("/issues/" + issue), null, member).getStatus())
                .as("stale READ allowed within the TTL: the documented worst case").isEqualTo(200);
        // ...but every WRITE runs in a read-write transaction and asks the database.
        assertThat(call(post("/issues"), Map.of("projectId", project, "title", "after removal"), member).getStatus())
                .as("writes are authoritative").isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issues WHERE title = 'after removal'", Integer.class))
                .isZero();
    }

    // --- helpers

    private void warm() throws Exception {
        for (int i = 0; i < 2; i++) {
            ok(call(get("/issues/" + issue), null, member));
        }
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
