package com.nexus.api.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.SqlCapture;
import com.nexus.api.team.application.service.TeamService;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 8.4 / ADR-041. Tenant escape: TenantIsolationIntegrationTest. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.nexus.api.support.SqlCapture")
class TeamIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private String owner;
    private String admin;
    private String member;
    private UUID memberId;
    private UUID adminId;
    private String org;
    private String teams;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("o-" + UUID.randomUUID() + "@example.com");
        String adminEmail = "a-" + UUID.randomUUID() + "@example.com";
        admin = login(adminEmail);
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "tm-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", adminEmail, "role", "ADMIN"), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        adminId = userId(adminEmail);
        memberId = userId(memberEmail);
        teams = "/organizations/" + org + "/teams";
    }

    @Test
    void anAdminCreatesTeamsAndEveryMemberSeesThem() throws Exception {
        MockHttpServletResponse created = call(post(teams), Map.of("name", " Platform ", "slug", "Platform",
                "description", "Owns <infra> & CI"), admin);
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode team = json(created);
        assertThat(team.get("slug").asString()).isEqualTo("platform");
        assertThat(team.get("name").asString()).isEqualTo("Platform");
        assertThat(team.get("description").asString()).isEqualTo("Owns <infra> & CI");
        String id = team.get("id").asString();
        assertThat(json(call(get(teams + "/" + id), null, member)).get("name").asString()).isEqualTo("Platform");
        assertThat(json(call(get(teams), null, member)).get("items")).hasSize(1);
    }

    @Test
    void aMemberWithoutTeamManageReadsButCannotChange() throws Exception {
        String id = team("sre");
        assertError(call(post(teams), Map.of("name", "x", "slug", "x"), member), 403, "forbidden");
        assertError(call(patch(teams + "/" + id), Map.of("name", "y", "expectedVersion", 0), member), 403, "forbidden");
        assertError(call(put(teams + "/" + id + "/members/" + memberId), null, member), 403, "forbidden");
        assertError(call(post(teams + "/" + id + "/archive"), null, member), 403, "forbidden");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_members WHERE team_id = ?::uuid", Integer.class, id))
                .isZero();
    }

    @Test
    void slugsAreUniquePerOrganizationArchivedIncluded() throws Exception {
        String id = team("payments");
        assertError(call(post(teams), Map.of("name", "P2", "slug", "PAYMENTS"), owner), 409, "team_slug_taken");
        ok(call(post(teams + "/" + id + "/archive"), null, owner));
        assertError(call(post(teams), Map.of("name", "P3", "slug", "payments"), owner), 409, "team_slug_taken");
        String other = id(call(post("/organizations"), Map.of("name", "B", "slug", "tm2-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + other + "/teams"), Map.of("name", "P", "slug", "payments"), owner));
    }

    @Test
    void updatesAreVersionCheckedAndTheSlugNeverChanges() throws Exception {
        String id = team("web");
        JsonNode renamed = json(call(patch(teams + "/" + id), Map.of("name", "Web Frontend", "slug", "hacked",
                "expectedVersion", 0), admin));
        assertThat(renamed.get("name").asString()).isEqualTo("Web Frontend");
        assertThat(renamed.get("slug").asString()).isEqualTo("web");
        MockHttpServletResponse stale = call(patch(teams + "/" + id), Map.of("name", "Old", "expectedVersion", 0), owner);
        assertError(stale, 409, "version_conflict");
        assertThat(json(stale).get("currentVersion").asLong()).isEqualTo(1);
        assertError(call(patch(teams + "/" + id), Map.of("name", "No version"), owner), 400, "validation_failed");
        assertError(call(post(teams), Map.of("name", "x", "slug", "bad slug<b>"), owner), 400, "invalid_request");
    }

    @Test
    void membersAreAnIdempotentSetOfOrganizationMembers() throws Exception {
        String id = team("oncall");
        assertThat(call(put(teams + "/" + id + "/members/" + memberId), null, admin).getStatus()).isEqualTo(201);
        assertThat(call(put(teams + "/" + id + "/members/" + memberId), null, admin).getStatus()).isEqualTo(204);
        assertThat(call(put(teams + "/" + id + "/members/" + adminId), null, admin).getStatus()).isEqualTo(201);
        JsonNode members = json(call(get(teams + "/" + id + "/members"), null, member));
        assertThat(members).extracting(m -> m.get("userId").asString())
                .containsExactly(memberId.toString(), adminId.toString());
        assertThat(members.get(0).get("displayName").asString()).isEqualTo("A");

        String outsiderEmail = "x-" + UUID.randomUUID() + "@example.com";
        login(outsiderEmail);
        assertError(call(put(teams + "/" + id + "/members/" + userId(outsiderEmail)), null, admin), 400,
                "invalid_request");
        assertError(call(put(teams + "/" + id + "/members/" + UUID.randomUUID()), null, admin), 400, "invalid_request");

        assertThat(call(delete(teams + "/" + id + "/members/" + memberId), null, admin).getStatus()).isEqualTo(204);
        assertThat(call(delete(teams + "/" + id + "/members/" + memberId), null, admin).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ?::uuid "
                + "AND type IN ('TEAM_MEMBER_ADDED', 'TEAM_MEMBER_REMOVED')", Integer.class, id))
                .as("idempotent repeats record nothing").isEqualTo(3);
    }

    @Test
    void leavingTheOrganizationRemovesYouFromItsTeamsInTheSameTransaction() throws Exception {
        String id = team("db");
        ok(call(put(teams + "/" + id + "/members/" + memberId), null, owner));
        ok(call(delete("/organizations/" + org + "/members/" + memberId), null, owner));
        assertThat(json(call(get(teams + "/" + id + "/members"), null, owner))).isEmpty();
    }

    /**
     * Added to a team WHILE being removed from the organization: the add waits on the membership row
     * (locked by the removal), then finds it gone - a clean 400, no orphan row, no 500 from the FK.
     */
    @Test
    void anAddRacingTheOrganizationRemovalWaitsAndFindsTheMembershipGone() throws Exception {
        String id = team("race");
        CountDownLatch removing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> removal = pool.submit(() -> transactions.executeWithoutResult(s -> {
                jdbc.update("DELETE FROM organization_members WHERE organization_id = ?::uuid AND user_id = ?", org,
                        memberId);
                removing.countDown();
                await(release);
            }));
            await(removing);
            Future<MockHttpServletResponse> adding = pool.submit(() ->
                    call(put(teams + "/" + id + "/members/" + memberId), null, owner));
            awaitBlockedOnALock();
            release.countDown();
            removal.get();
            assertError(adding.get(), 400, "invalid_request");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM team_members WHERE team_id = ?::uuid", Integer.class,
                    id)).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void archivedTeamsAreReadOnlyButPeopleCanStillBeRemoved() throws Exception {
        String id = team("legacy");
        ok(call(put(teams + "/" + id + "/members/" + memberId), null, owner));
        JsonNode archived = json(call(post(teams + "/" + id + "/archive"), null, owner));
        assertThat(archived.get("archived").asBoolean()).isTrue();
        ok(call(post(teams + "/" + id + "/archive"), null, owner));   // idempotent
        assertError(call(patch(teams + "/" + id), Map.of("name", "x", "expectedVersion", 1), owner), 409,
                "team_archived");
        assertError(call(put(teams + "/" + id + "/members/" + adminId), null, owner), 409, "team_archived");
        assertThat(call(delete(teams + "/" + id + "/members/" + memberId), null, owner).getStatus()).isEqualTo(204);
        assertThat(json(call(post(teams + "/" + id + "/restore"), null, owner)).get("archived").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ?::uuid "
                + "AND type = 'TEAM_ARCHIVED'", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void theMemberCapHoldsUnderConcurrentAdds() throws Exception {
        String id = team("big");
        List<UUID> people = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String email = "p" + i + "-" + UUID.randomUUID() + "@example.com";
            login(email);
            ok(call(post("/organizations/" + org + "/members"), Map.of("email", email, "role", "MEMBER"), owner));
            people.add(userId(email));
        }
        // Fill the team up to MAX - 2 with bulk users who are real organization members.
        int filler = TeamService.MAX_MEMBERS - 2;
        jdbc.update("INSERT INTO users (id, email, password_hash, display_name) SELECT gen_random_uuid(), "
                + "'bulk-' || g || '-' || ?::text || '@example.com', 'x', 'B' FROM generate_series(1, ?) g", id, filler);
        jdbc.update("INSERT INTO organization_members (id, organization_id, user_id, role_id) SELECT gen_random_uuid(), "
                + "?::uuid, u.id, (SELECT role_id FROM organization_members WHERE organization_id = ?::uuid LIMIT 1) "
                + "FROM users u WHERE u.email LIKE 'bulk-%-' || ?::text || '@example.com'", org, org, id);
        jdbc.update("INSERT INTO team_members (team_id, user_id, organization_member_id) SELECT ?::uuid, om.user_id, "
                + "om.id FROM organization_members om JOIN users u ON u.id = om.user_id "
                + "WHERE u.email LIKE 'bulk-%-' || ?::text || '@example.com'", id, id);

        List<Integer> statuses = concurrently(6, i -> call(put(teams + "/" + id + "/members/" + people.get(i)), null,
                owner).getStatus());
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(2);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_members WHERE team_id = ?::uuid", Integer.class, id))
                .isEqualTo(TeamService.MAX_MEMBERS);
        UUID existing = jdbc.queryForObject("SELECT user_id FROM team_members WHERE team_id = ?::uuid "
                + "ORDER BY user_id LIMIT 1", UUID.class, id);
        assertThat(call(put(teams + "/" + id + "/members/" + existing), null, owner).getStatus()).isEqualTo(204);
    }

    @Test
    void theListIsPaginatedOldestFirstOnItsIndex() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ids.add(team("t" + i));
        }
        JsonNode first = json(call(get(teams + "?limit=2"), null, member));
        assertThat(first.get("items")).extracting(t -> t.get("id").asString()).containsExactly(ids.get(0), ids.get(1));
        JsonNode second = json(call(get(teams + "?limit=2&cursor=" + first.get("nextCursor").asString()), null, member));
        assertThat(second.get("items")).extracting(t -> t.get("id").asString()).containsExactly(ids.get(2));

        jdbc.update("INSERT INTO teams (id, organization_id, name, slug, created_at) SELECT gen_random_uuid(), "
                + "?::uuid, 'bulk', 'bulk-' || g, now() + g * interval '1 minute' FROM generate_series(1, 300) g", org);
        jdbc.execute("ANALYZE teams");
        SqlCapture.clear();
        ok(call(get(teams + "?limit=1&cursor=" + first.get("nextCursor").asString()), null, member));
        String sql = SqlCapture.statements().stream().filter(s -> s.contains("from teams") && s.contains("order by"))
                .reduce((a, b) -> b).orElseThrow();
        assertThat(explain(sql)).contains("idx_teams_organization_created").doesNotContain("Sort");
    }

    // --- helpers

    private String explain(String sql) {
        assertThat(sql.chars().filter(c -> c == '?').count()).as(sql).isEqualTo(4);
        return jdbc.execute((ConnectionCallback<String>) connection -> {
            try (Statement st = connection.createStatement()) {
                st.execute("SET enable_seqscan = off");
            }
            StringBuilder plan = new StringBuilder();
            try (var explain = connection.prepareStatement("EXPLAIN " + sql)) {
                explain.setObject(1, UUID.fromString(org));
                explain.setObject(2, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC));
                explain.setObject(3, UUID.randomUUID());
                explain.setInt(4, 2);
                try (ResultSet rs = explain.executeQuery()) {
                    while (rs.next()) {
                        plan.append(rs.getString(1)).append('\n');
                    }
                }
            } finally {
                try (Statement st = connection.createStatement()) {
                    st.execute("RESET enable_seqscan");
                }
            }
            return plan.toString();
        });
    }

    private void awaitBlockedOnALock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND query ILIKE '%organization_members%'", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the add never waited on the membership row: it is not locked");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private interface Task<T> {
        T run(int i) throws Exception;
    }

    private static <T> List<T> concurrently(int n, Task<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    go.await();
                    return task.run(index);
                }));
            }
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private String team(String slug) throws Exception {
        return id(call(post(teams), Map.of("name", slug, "slug", slug), owner));
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private void assertError(MockHttpServletResponse r, int status, String code) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        assertThat(json(r).get("error").asString()).isEqualTo(code);
    }

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        return objectMapper.readTree(r.getContentAsString());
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
