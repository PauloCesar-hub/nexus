package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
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

/**
 * Regression (found while building ADR-025): leaving organization A reconciled
 * the person's assignments in EVERY organization. With assignments in A and B,
 * the access check for B entered a second tenant and failed (ADR-022) - the
 * cleanup could never succeed. It must stay inside A and leave B untouched.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class CrossTenantReconciliationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relay;

    @Test
    void leavingOneOrganizationTouchesOnlyThatOrganizationsAssignments() throws Exception {
        String ownerA = login("a-" + UUID.randomUUID() + "@example.com");
        String ownerB = login("b-" + UUID.randomUUID() + "@example.com");
        String workerEmail = "w-" + UUID.randomUUID() + "@example.com";
        String worker = login(workerEmail);
        UUID workerId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, workerEmail);

        UUID issueA = assignedIssue(ownerA, workerEmail, workerId, "XTA");
        UUID issueB = assignedIssue(ownerB, workerEmail, workerId, "XTB");
        UUID orgA = jdbc.queryForObject("SELECT p.organization_id FROM issues i JOIN projects p ON p.id = i.project_id "
                + "WHERE i.id = ?", UUID.class, issueA);

        assertThat(call(delete("/organizations/" + orgA + "/members/" + workerId), null, worker).getStatus())
                .isEqualTo(204);
        relay.drainAll();

        assertThat(assignee(issueA)).as("left A: unassigned there").isNull();
        assertThat(assignee(issueB)).as("still in B: untouched").isEqualTo(workerId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = 'MemberRemovedFromOrganization' "
                + "AND payload->>'organizationId' = ? AND published_at IS NULL", Integer.class, orgA.toString()))
                .as("the departure event was delivered, not stuck in retries").isZero();
    }

    private UUID assignedIssue(String owner, String workerEmail, UUID workerId, String key) throws Exception {
        UUID org = id(call(post("/organizations"), Map.of("name", key, "slug", key.toLowerCase(java.util.Locale.ROOT) + "-"
                + UUID.randomUUID().toString().substring(0, 8)), owner));
        status(call(post("/organizations/" + org + "/members"), Map.of("email", workerEmail, "role", "MEMBER"), owner));
        UUID project = id(call(post("/projects"), Map.of("organizationId", org, "name", key, "key", key,
                "visibility", "ORGANIZATION"), owner));
        UUID issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
        status(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", workerId, "expectedVersion", 0), owner));
        return issue;
    }

    private UUID assignee(UUID issue) {
        return jdbc.queryForObject("SELECT assignee_id FROM issues WHERE id = ?", UUID.class, issue);
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "X"), null);
        return "Bearer " + objectMapper.readTree(call(post("/auth/login"),
                Map.of("email", email, "password", "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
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

    private static void status(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
    }

    private UUID id(MockHttpServletResponse r) throws Exception {
        status(r);
        return UUID.fromString(objectMapper.readTree(r.getContentAsString()).get("id").asString());
    }
}
