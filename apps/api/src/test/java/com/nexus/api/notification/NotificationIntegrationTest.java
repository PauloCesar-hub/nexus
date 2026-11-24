package com.nexus.api.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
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
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** ROADMAP 5.4 / ADR-029: in-app notifications (messaging off: the outbox relay feeds the consumer locally). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture"})
@AutoConfigureMockMvc
class NotificationIntegrationTest extends AbstractPostgresIntegrationTest {

    record User(String bearer, UUID id, String email) {
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relay;

    private User owner;
    private User member;
    private UUID org;

    @BeforeEach
    void setUp() throws Exception {
        relay.drainAll();
        owner = user("own");
        member = user("mem");
        org = id(call(post("/organizations"), Map.of("name", "N", "slug", "n-" + suffix()), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", member.email(), "role", "MEMBER"), owner));
    }

    @Test
    void anAssignmentNotifiesTheAssigneeButNeverTheAssigner() throws Exception {
        UUID issue = issue(project("ASG", "ORGANIZATION"));
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", member.id(), "expectedVersion", 0), owner));
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", owner.id(), "expectedVersion", 1), owner));
        relay.drainAll();

        JsonNode mine = items(member);
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("type").asString()).isEqualTo("ISSUE_ASSIGNED");
        assertThat(mine.get(0).get("issueId").asString()).isEqualTo(issue.toString());
        assertThat(mine.get(0).get("actorId").asString()).isEqualTo(owner.id().toString());
        assertThat(mine.get(0).get("organizationId").asString()).isEqualTo(org.toString());
        assertThat(items(owner)).as("self-assignment notifies nobody").isEmpty();
    }

    @Test
    void aStatusChangeNotifiesAssigneeAndCreatorExceptWhoeverChangedIt() throws Exception {
        UUID issue = issue(project("STS", "ORGANIZATION"));                    // created by owner
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", member.id(), "expectedVersion", 0), owner));
        ok(call(patch("/issues/" + issue + "/status"), Map.of("status", "IN_PROGRESS", "expectedVersion", 1), member));
        relay.drainAll();

        JsonNode ownerItems = items(owner);
        assertThat(ownerItems).hasSize(1);
        assertThat(ownerItems.get(0).get("type").asString()).isEqualTo("ISSUE_STATUS_CHANGED");
        assertThat(ownerItems.get(0).get("data").get("to").asString()).isEqualTo("IN_PROGRESS");
        assertThat(items(member)).extracting(n -> n.get("type").asString()).containsExactly("ISSUE_ASSIGNED");
    }

    @Test
    void aNewIssueNotifiesTheProjectsExplicitMembers() throws Exception {
        UUID project = project("NEW", "PRIVATE");
        ok(call(post("/projects/" + project + "/members"), Map.of("email", member.email()), owner));
        issue(project);
        relay.drainAll();
        assertThat(items(member)).extracting(n -> n.get("type").asString()).containsExactly("ISSUE_CREATED");
    }

    @Test
    void someoneWhoLostAccessBeforeDeliveryGetsNothing() throws Exception {
        UUID project = project("LST", "PRIVATE");
        ok(call(post("/projects/" + project + "/members"), Map.of("email", member.email()), owner));
        issue(project);
        ok(call(delete("/projects/" + project + "/members/" + member.id()), null, owner));
        relay.drainAll();   // late delivery: access is checked now, not when the event happened
        assertThat(items(member)).isEmpty();
    }

    @Test
    void revokingProjectAccessHidesAlreadyDeliveredNotifications() throws Exception {
        UUID project = project("REV", "PRIVATE");
        ok(call(post("/projects/" + project + "/members"), Map.of("email", member.email()), owner));
        issue(project);
        relay.drainAll();
        assertThat(items(member)).hasSize(1);
        String notificationId = items(member).get(0).get("id").asString();

        ok(call(delete("/projects/" + project + "/members/" + member.id()), null, owner));

        assertThat(items(member)).isEmpty();
        assertThat(json(call(get("/me/notifications/unread-count"), null, member)).get("unread").asInt()).isZero();
        assertThat(call(post("/me/notifications/" + notificationId + "/read"), null, member).getStatus())
                .isEqualTo(404);
        assertThat(json(call(post("/me/notifications/read-all"), null, member)).get("marked").asInt()).isZero();
    }

    @Test
    void aCreatorWhoCanNoLongerSeeTheProjectIsNotNotified() throws Exception {
        UUID project = project("BLD", "ORGANIZATION");
        UUID issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), member));   // member creates
        ok(call(patch("/projects/" + project + "/visibility"), Map.of("visibility", "PRIVATE"), owner));
        ok(call(patch("/issues/" + issue + "/status"), Map.of("status", "IN_PROGRESS", "expectedVersion", 0), owner));
        relay.drainAll();
        // Still the creator, but blind to the now-private project: notifying would leak its activity.
        assertThat(items(member)).isEmpty();
    }

    @Test
    void readingIsIdempotentAndOnlyEverAboutYourOwnNotifications() throws Exception {
        UUID issue = issue(project("RD", "ORGANIZATION"));
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", member.id(), "expectedVersion", 0), owner));
        relay.drainAll();
        String id = items(member).get(0).get("id").asString();
        assertThat(json(call(get("/me/notifications/unread-count"), null, member)).get("unread").asInt()).isEqualTo(1);

        String baseline = withoutTimestamp(call(post("/me/notifications/" + UUID.randomUUID() + "/read"), null, owner));
        MockHttpServletResponse someoneElses = call(post("/me/notifications/" + id + "/read"), null, owner);
        assertThat(someoneElses.getStatus()).isEqualTo(404);
        assertThat(withoutTimestamp(someoneElses)).isEqualTo(baseline);

        for (int i = 0; i < 2; i++) {
            assertThat(call(post("/me/notifications/" + id + "/read"), null, member).getStatus()).isEqualTo(204);
        }
        assertThat(items(member).get(0).get("readAt").isNull()).isFalse();
        assertThat(json(call(get("/me/notifications?unread=true"), null, member)).get("items")).isEmpty();
        assertThat(json(call(get("/me/notifications/unread-count"), null, member)).get("unread").asInt()).isZero();
    }

    @Test
    void readAllMarksEverythingAndPagesWalkWithoutDuplicates() throws Exception {
        UUID project = project("PG", "ORGANIZATION");
        for (int i = 0; i < 5; i++) {
            UUID issue = issue(project);
            ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", member.id(), "expectedVersion", 0),
                    owner));
        }
        relay.drainAll();
        List<String> seen = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = json(call(get("/me/notifications?limit=2" + (cursor == null ? "" : "&cursor=" + cursor)),
                    null, member));
            page.get("items").forEach(n -> seen.add(n.get("id").asString()));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);
        assertThat(seen).hasSize(5).doesNotHaveDuplicates();
        assertThat(json(call(post("/me/notifications/read-all"), null, member)).get("marked").asInt()).isEqualTo(5);
        assertThat(json(call(get("/me/notifications/unread-count"), null, member)).get("unread").asInt()).isZero();
    }

    @Test
    void aDuplicateEventCreatesOneNotification() throws Exception {
        UUID issue = issue(project("DUP", "ORGANIZATION"));
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", member.id(), "expectedVersion", 0), owner));
        relay.drainAll();
        jdbc.update("UPDATE outbox_events SET published_at = NULL, available_at = now() "
                + "WHERE event_type = 'IssueAssigned' AND payload->>'issueId' = ?", issue.toString());
        relay.drainAll();
        assertThat(items(member)).hasSize(1);
    }

    @Test
    void leavingTheOrganizationDeletesItsNotificationsForThatPerson() throws Exception {
        UUID issue = issue(project("LV", "ORGANIZATION"));
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", member.id(), "expectedVersion", 0), owner));
        relay.drainAll();
        assertThat(items(member)).hasSize(1);
        ok(call(delete("/organizations/" + org + "/members/" + member.id()), null, member));
        relay.drainAll();
        assertThat(items(member)).isEmpty();
    }

    @Test
    void theListingIsServedByTheRecipientTimeIndexWithoutASort() throws Exception {
        UUID project = project("IDX", "ORGANIZATION");
        jdbc.update("INSERT INTO notifications (id, recipient_id, tenant_id, type, issue_id, project_id, event_id, created_at) "
                + "SELECT gen_random_uuid(), ?, ?, 'ISSUE_ASSIGNED', gen_random_uuid(), ?, gen_random_uuid(), "
                + "now() - g * interval '1 minute' FROM generate_series(1, 300) g", member.id(), org, project);
        jdbc.execute("ANALYZE notifications");
        String cursor = json(call(get("/me/notifications?limit=1"), null, member)).get("nextCursor").asString();
        SqlCapture.clear();
        ok(call(get("/me/notifications?limit=1&cursor=" + cursor), null, member));
        String sql = SqlCapture.statements().stream().filter(s -> s.contains("from notifications"))
                .reduce((a, b) -> b).orElseThrow();
        String plan = jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder out = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + sql)) {
                explain.setObject(1, member.id());
                explain.setObject(2, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
                explain.setObject(3, UUID.randomUUID());
                explain.setInt(4, 2);
                try (ResultSet rs = explain.executeQuery()) {
                    while (rs.next()) {
                        out.append(rs.getString(1)).append('\n');
                    }
                }
            } finally {
                try (Statement st = connection.createStatement()) {
                    st.execute("RESET enable_seqscan");
                }
            }
            return out.toString();
        });
        assertThat(plan).as("plan for:%n%s%n%s", sql, plan).contains("idx_notifications_recipient_created")
                .doesNotContain("Sort");
    }

    // --- helpers

    private JsonNode items(User who) throws Exception {
        return json(call(get("/me/notifications?limit=100"), null, who)).get("items");
    }

    private UUID project(String key, String visibility) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", org, "name", key, "key", key,
                "visibility", visibility), owner));
    }

    private UUID issue(UUID project) throws Exception {
        return id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
    }

    private User user(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", name), null);
        String bearer = "Bearer " + json(call(post("/auth/login"), Map.of("email", email, "password", "s3cret1234"),
                null)).get("accessToken").asString();
        return new User(bearer, jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email), email);
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, User who)
            throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        if (who != null) {
            request.header(HttpHeaders.AUTHORIZATION, who.bearer());
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private static void ok(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
    }

    private UUID id(MockHttpServletResponse r) throws Exception {
        ok(r);
        return UUID.fromString(json(r).get("id").asString());
    }

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        return objectMapper.readTree(r.getContentAsString());
    }

    private String withoutTimestamp(MockHttpServletResponse r) throws Exception {
        ObjectNode node = (ObjectNode) json(r);
        node.remove("timestamp");
        return node.toString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
