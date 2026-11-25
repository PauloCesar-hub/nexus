package com.nexus.api.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 2.2 / ADR-013 - the RBAC foundation. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class RbacIntegrationTest extends AbstractPostgresIntegrationTest {

    /** The matrix in ADR-013 / V4. Changing it is a security decision: update the ADR too. */
    private static final Map<String, Set<String>> EXPECTED_MATRIX = Map.of(
            "OWNER", Set.of("member.read", "project.create", "member.manage", "owner.manage", "project.manage",
                    "audit.read", "team.manage"),
            "ADMIN", Set.of("member.read", "project.create", "member.manage", "project.manage", "audit.read",
                    "team.manage"),
            "MEMBER", Set.of("member.read"));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void seededMatrixIsExactlyTheDocumentedOne() {
        Map<String, Set<String>> actual = new HashMap<>();
        jdbc.query("SELECT r.name, p.code FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
                + "JOIN permissions p ON p.id = rp.permission_id", rs -> {
                    actual.computeIfAbsent(rs.getString(1), k -> new TreeSet<>()).add(rs.getString(2));
                });
        assertThat(actual).isEqualTo(EXPECTED_MATRIX);
    }

    @Test
    void everyPermissionInCodeExistsInTheDatabaseAndViceVersa() {
        Set<String> inCode = Arrays.stream(OrganizationPermission.values())
                .map(OrganizationPermission::code).collect(Collectors.toSet());
        Set<String> inDb = Set.copyOf(jdbc.queryForList("SELECT code FROM permissions", String.class));
        assertThat(inDb).isEqualTo(inCode);
    }

    @Test
    void ownerAndAdminCanCreateProjectsMemberGets403AndNothingIsWritten() throws Exception {
        String owner = login("owner");
        UUID org = create("/organizations", Map.of("name", "R", "slug", "r-" + suffix()), owner);
        String admin = loginAsMember("admin", org, "ADMIN");
        String member = loginAsMember("member", org, "MEMBER");

        assertThat(createProject(owner, org, "OWN").getStatus()).isEqualTo(201);
        assertThat(createProject(admin, org, "ADM").getStatus()).isEqualTo(201);

        int before = jdbc.queryForObject("SELECT count(*) FROM projects WHERE organization_id = ?", Integer.class, org);
        MockHttpServletResponse forbidden = createProject(member, org, "MEM");
        assertThat(forbidden.getStatus()).isEqualTo(403);
        assertThat(objectMapper.readTree(forbidden.getContentAsString()).get("error").asString()).isEqualTo("forbidden");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM projects WHERE organization_id = ?", Integer.class, org))
                .isEqualTo(before);
    }

    @Test
    void nonMemberStillGetsTheUniform404NotA403() throws Exception {
        String owner = login("owner");
        UUID org = create("/organizations", Map.of("name", "R", "slug", "r-" + suffix()), owner);
        String stranger = login("stranger");

        assertThat(createProject(stranger, org, "STR").getStatus()).isEqualTo(404);
        assertThat(createProject(stranger, UUID.randomUUID(), "STR").getStatus()).isEqualTo(404);
    }

    // --- helpers

    private MockHttpServletResponse createProject(String bearer, UUID org, String key) throws Exception {
        return mockMvc.perform(post("/projects").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("organizationId", org, "name", key, "key", key))))
                .andReturn().getResponse();
    }

    /** Registers a user and inserts the membership directly (member management arrives in the next PR). */
    private String loginAsMember(String name, UUID org, String role) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        String bearer = login(name, email);
        jdbc.update("INSERT INTO organization_members (id, organization_id, user_id, role_id, created_at) "
                + "SELECT gen_random_uuid(), ?, u.id, r.id, now() FROM users u, roles r WHERE u.email = ? AND r.name = ?",
                org, email, role);
        return bearer;
    }

    private UUID create(String url, Object body, String bearer) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(post(url).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return UUID.fromString(objectMapper.readTree(response.getContentAsString()).get("id").asString());
    }

    private String login(String name) throws Exception {
        return login(name, name + "-" + UUID.randomUUID() + "@example.com");
    }

    private String login(String name, String email) throws Exception {
        mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(
                objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234", "displayName", name))));
        String body = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(
                        objectMapper.writeValueAsString(Map.of("email", email, "password", "s3cret1234"))))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + objectMapper.readTree(body).get("accessToken").asString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
