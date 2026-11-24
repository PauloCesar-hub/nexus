package com.nexus.api.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/** ROADMAP Phase 4 / ADR-024: the audit trail - write path, append-only storage, tenant-scoped read API. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture"})
@AutoConfigureMockMvc
class AuditTrailIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private com.nexus.api.shared.infrastructure.outbox.OutboxRelay outboxRelay;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private String owner;
    private UUID ownerId;
    private UUID org;

    @BeforeEach
    void setUp() throws Exception {
        String email = "aud-" + UUID.randomUUID() + "@example.com";
        owner = login(email);
        ownerId = UUID.fromString(json(call(get("/me"), null, owner)).get("userId").asString());
        org = id(call(post("/organizations"), Map.of("name", "SECRET-ORG-NAME", "slug", "a-" + suffix()), owner));
    }

    @Test
    void everyActionLeavesOneRecordInItsTenantWithTheCallerAsActor() throws Exception {
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        String member = login(memberEmail);
        UUID memberId = UUID.fromString(json(call(get("/me"), null, member)).get("userId").asString());
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        ok(call(patch("/organizations/" + org + "/members/" + memberId), Map.of("role", "ADMIN"), owner));
        UUID project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "AUD"), owner));
        ok(call(patch("/projects/" + project + "/visibility"), Map.of("visibility", "ORGANIZATION"), owner));
        UUID issue = id(call(post("/issues"), Map.of("projectId", project, "title", "SECRET-TITLE"), owner));
        ok(call(patch("/issues/" + issue + "/status"), Map.of("status", "IN_PROGRESS", "expectedVersion", 0), owner));
        ok(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", memberId, "expectedVersion", 1), owner));
        ok(call(post("/issues/" + issue + "/comments"), Map.of("body", "SECRET-COMMENT-BODY"), owner));
        ok(call(delete("/issues/" + issue + "?expectedVersion=2"), null, owner));
        ok(call(post("/issues/" + issue + "/restore"), Map.of("expectedVersion", 3), owner));
        ok(call(delete("/organizations/" + org + "/members/" + memberId), null, owner));
        outboxRelay.drainAll();   // the unassignment is an outbox consumer (ADR-025)

        List<String> types = new ArrayList<>();
        for (JsonNode e : trail("")) {
            types.add(e.get("type").asString());
            assertThat(e.get("actorId").asString()).as(e.toString()).isEqualTo(ownerId.toString());
        }
        assertThat(types.subList(0, 12)).containsExactly(   // newest first
                // The unassignment runs AFTER the removal committed (AssigneeReconciliation), so it is newer.
                "ISSUE_UNASSIGNED_ON_ACCESS_LOSS", "MEMBER_REMOVED", "ISSUE_RESTORED", "ISSUE_TRASHED",
                "COMMENT_ADDED", "ISSUE_ASSIGNED", "ISSUE_STATUS_CHANGED", "ISSUE_CREATED",
                "PROJECT_VISIBILITY_CHANGED", "PROJECT_CREATED", "ROLE_CHANGED", "MEMBER_ADDED");
        // Creating the organization and making its creator OWNER are one transaction: no meaningful order.
        assertThat(types.subList(12, types.size())).containsExactlyInAnyOrder("ORGANIZATION_CREATED", "MEMBER_ADDED");

        JsonNode status = trail("&type=ISSUE_STATUS_CHANGED").get(0);
        assertThat(status.get("resourceId").asString()).isEqualTo(issue.toString());
        assertThat(status.get("metadata").get("from").asString()).isEqualTo("BACKLOG");   // jsonb: compare fields,
        assertThat(status.get("metadata").get("to").asString()).isEqualTo("IN_PROGRESS"); // not key order
        JsonNode role = trail("&type=ROLE_CHANGED").get(0);
        assertThat(role.get("resourceId").asString()).isEqualTo(memberId.toString());
        assertThat(role.get("metadata").get("from").asString()).isEqualTo("MEMBER");
        assertThat(role.get("metadata").get("to").asString()).isEqualTo("ADMIN");
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT tenant_id) FROM audit_events WHERE tenant_id = ?",
                Integer.class, org)).isEqualTo(1);
    }

    @Test
    void theTrailNeverStoresUserTextOrEmails() throws Exception {
        UUID project = id(call(post("/projects"), Map.of("organizationId", org, "name", "SECRET-PROJECT-NAME",
                "key", "TXT"), owner));
        UUID issue = id(call(post("/issues"), Map.of("projectId", project, "title", "SECRET-TITLE"), owner));
        ok(call(post("/issues/" + issue + "/comments"), Map.of("body", "SECRET-COMMENT-BODY"), owner));

        String everything = String.join("\n", jdbc.queryForList(
                "SELECT metadata::text FROM audit_events WHERE tenant_id = ?", String.class, org));
        assertThat(everything).doesNotContain("SECRET").doesNotContain("@example.com");
    }

    @Test
    void registrationIsAPlatformEventInNoOrganizationsTrail() throws Exception {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE type = 'USER_REGISTERED' "
                + "AND resource_id = ? AND tenant_id IS NULL AND actor_id = ?", Integer.class, ownerId, ownerId))
                .isEqualTo(1);
        assertThat(trail("&type=USER_REGISTERED")).isEmpty();
    }

    @Test
    void theTableIsAppendOnlyWhoeverAsks() {
        for (String sql : List.of("UPDATE audit_events SET type = 'TAMPERED' WHERE tenant_id = '" + org + "'",
                "DELETE FROM audit_events WHERE tenant_id = '" + org + "'", "TRUNCATE audit_events")) {
            assertThatThrownBy(() -> jdbc.execute(sql)).as(sql).rootCause()
                    .hasMessageContaining("audit_events is append-only (ADR-024): " + sql.split(" ")[0] + " refused");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE tenant_id = ?", Integer.class, org))
                .isEqualTo(2);   // ORGANIZATION_CREATED + the owner's MEMBER_ADDED, untouched
    }

    @Test
    void noAuditMeansNoAction() throws Exception {
        UUID project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "ATO"), owner));
        jdbc.execute("CREATE FUNCTION test_refuse_issue_audit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.type = 'ISSUE_CREATED' THEN RAISE EXCEPTION 'audit store down'; END IF; RETURN NEW; END; $$");
        jdbc.execute("CREATE TRIGGER test_refuse_issue_audit BEFORE INSERT ON audit_events "
                + "FOR EACH ROW EXECUTE FUNCTION test_refuse_issue_audit()");
        try {
            assertThat(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner).getStatus())
                    .isEqualTo(500);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM issues WHERE project_id = ?", Integer.class, project))
                    .as("the issue must be rolled back with its missing audit record").isZero();
        } finally {
            jdbc.execute("DROP TRIGGER test_refuse_issue_audit ON audit_events");
            jdbc.execute("DROP FUNCTION test_refuse_issue_audit()");
        }
    }

    @Test
    void onlyOwnersAndAdminsReadItAndStrangersCannotTellItExists() throws Exception {
        String memberEmail = "r-" + UUID.randomUUID() + "@example.com";
        String member = login(memberEmail);
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        MockHttpServletResponse forbidden = call(get("/organizations/" + org + "/audit-events"), null, member);
        assertThat(forbidden.getStatus()).isEqualTo(403);
        assertThat(json(forbidden).get("error").asString()).isEqualTo("forbidden");

        String stranger = login("s-" + UUID.randomUUID() + "@example.com");
        String baseline = withoutTimestamp(call(get("/organizations/" + UUID.randomUUID() + "/audit-events"), null,
                stranger));
        MockHttpServletResponse escape = call(get("/organizations/" + org + "/audit-events"), null, stranger);
        assertThat(escape.getStatus()).isEqualTo(404);
        assertThat(withoutTimestamp(escape)).isEqualTo(baseline);
    }

    @Test
    void anotherTenantsActionsNeverAppear() throws Exception {
        String other = login("o-" + UUID.randomUUID() + "@example.com");
        UUID otherOrg = id(call(post("/organizations"), Map.of("name", "B", "slug", "b-" + suffix()), other));
        UUID otherProject = id(call(post("/projects"), Map.of("organizationId", otherOrg, "name", "B", "key", "BBB"),
                other));
        Set<String> mine = new HashSet<>();
        for (JsonNode e : trail("")) {
            mine.add(e.get("resourceId").asString());
        }
        assertThat(mine).doesNotContain(otherOrg.toString(), otherProject.toString());
        assertThat(call(get("/organizations/" + otherOrg + "/audit-events"), null, owner).getStatus()).isEqualTo(404);
    }

    @Test
    void pagesFiltersAndCursorsBehave() throws Exception {
        UUID project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "PAG"), owner));
        for (int i = 0; i < 5; i++) {
            id(call(post("/issues"), Map.of("projectId", project, "title", "t" + i), owner));
        }
        Set<String> seen = new HashSet<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode page = json(call(get("/organizations/" + org + "/audit-events?type=ISSUE_CREATED&limit=2"
                    + (cursor == null ? "" : "&cursor=" + cursor)), null, owner));
            page.get("items").forEach(e -> assertThat(seen.add(e.get("id").asString())).isTrue());
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
            pages++;
        } while (cursor != null);
        assertThat(seen).hasSize(5);
        assertThat(pages).isEqualTo(3);

        assertThat(trail("&resourceId=" + project)).extracting(e -> e.get("type").asString())
                .containsExactly("PROJECT_CREATED");
        assertThat(trail("&actorId=" + UUID.randomUUID())).isEmpty();
        assertThat(call(get("/organizations/" + org + "/audit-events?type=NOPE"), null, owner).getStatus())
                .isEqualTo(400);
        String typed = json(call(get("/organizations/" + org + "/audit-events?type=ISSUE_CREATED&limit=1"), null,
                owner)).get("nextCursor").asString();
        assertThat(call(get("/organizations/" + org + "/audit-events?limit=1&cursor=" + typed), null, owner)
                .getStatus()).as("a cursor is bound to its filters").isEqualTo(400);
    }

    @Test
    void theListingIsServedByTheTenantTimeIndexWithoutASort() throws Exception {
        jdbc.update("INSERT INTO audit_events (tenant_id, type, metadata, occurred_at) "
                + "SELECT ?, 'ISSUE_CREATED', '{}'::jsonb, now() - g * interval '1 minute' FROM generate_series(1, 300) g",
                org);
        jdbc.execute("ANALYZE audit_events");
        String cursor = json(call(get("/organizations/" + org + "/audit-events?limit=1"), null, owner))
                .get("nextCursor").asString();
        SqlCapture.clear();
        ok(call(get("/organizations/" + org + "/audit-events?limit=1&cursor=" + cursor), null, owner));
        String sql = SqlCapture.statements().stream().filter(s -> s.contains("from audit_events"))
                .reduce((a, b) -> b).orElseThrow();
        String plan = jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder out = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + sql)) {
                explain.setObject(1, org);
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
        assertThat(plan).as("plan for:%n%s%n%s", sql, plan).contains("idx_audit_events_tenant_occurred")
                .doesNotContain("Sort");
    }

    // --- helpers

    private JsonNode trail(String query) throws Exception {
        return json(call(get("/organizations/" + org + "/audit-events?limit=100" + query), null, owner)).get("items");
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "A"), null);
        return "Bearer " + json(call(post("/auth/login"), Map.of("email", email, "password", "s3cret1234"), null))
                .get("accessToken").asString();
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

    private void ok(MockHttpServletResponse r) throws Exception {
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
