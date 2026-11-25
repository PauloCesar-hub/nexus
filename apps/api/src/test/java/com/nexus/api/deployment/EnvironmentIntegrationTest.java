package com.nexus.api.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.deployment.application.service.EnvironmentService;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 8.1 / ADR-038: environments of a project. Tenant escape: TenantIsolationIntegrationTest. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class EnvironmentIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private String owner;
    private String member;
    private String org;
    private String project;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("o-" + UUID.randomUUID() + "@example.com");
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "env-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "ENV",
                "visibility", "ORGANIZATION"), owner));
        base = "/projects/" + project + "/environments";
    }

    @Test
    void aManagerCreatesEnvironmentsAndEveryProjectMemberReadsThem() throws Exception {
        MockHttpServletResponse created = call(post(base), Map.of("name", "  Production ", "tier", "production"), owner);
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode prod = json(created);
        assertThat(prod.get("name").asString()).isEqualTo("production");
        assertThat(prod.get("tier").asString()).isEqualTo("PRODUCTION");
        assertThat(prod.get("archived").asBoolean()).isFalse();
        ok(call(post(base), Map.of("name", "dev", "tier", "DEVELOPMENT"), owner));

        JsonNode list = json(call(get(base), null, member));
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("name").asString()).as("ordered by name").isEqualTo("dev");
        assertThat(json(call(get(base + "/" + prod.get("id").asString()), null, member)).get("name").asString())
                .isEqualTo("production");
    }

    @Test
    void aMemberWithoutProjectManageMayReadButNotChange() throws Exception {
        String env = id(call(post(base), Map.of("name", "staging", "tier", "STAGING"), owner));
        assertError(call(post(base), Map.of("name", "mine", "tier", "STAGING"), member), 403, "forbidden");
        assertError(call(patch(base + "/" + env), Map.of("tier", "PRODUCTION", "expectedVersion", 0), member),
                403, "forbidden");
        assertError(call(post(base + "/" + env + "/archive"), null, member), 403, "forbidden");
        assertThat(count("SELECT count(*) FROM environments WHERE project_id = ?::uuid", project)).isEqualTo(1);
    }

    @Test
    void aPrivateProjectsEnvironmentsAreInvisibleToNonMembers() throws Exception {
        String secret = id(call(post("/projects"), Map.of("organizationId", org, "name", "S", "key", "SEC",
                "visibility", "PRIVATE"), owner));
        ok(call(post("/projects/" + secret + "/environments"), Map.of("name", "prod", "tier", "PRODUCTION"), owner));
        assertError(call(get("/projects/" + secret + "/environments"), null, member), 404, "project_not_found");
    }

    @Test
    void namesAreUniquePerProjectArchivedOnesIncluded() throws Exception {
        String env = id(call(post(base), Map.of("name", "prod", "tier", "PRODUCTION"), owner));
        assertError(call(post(base), Map.of("name", "PROD", "tier", "STAGING"), owner), 409, "environment_name_taken");
        ok(call(post(base + "/" + env + "/archive"), null, owner));
        assertError(call(post(base), Map.of("name", "prod", "tier", "STAGING"), owner), 409, "environment_name_taken");
        String other = id(call(post("/projects"), Map.of("organizationId", org, "name", "Q", "key", "OTH"), owner));
        ok(call(post("/projects/" + other + "/environments"), Map.of("name", "prod", "tier", "PRODUCTION"), owner));
    }

    @Test
    void invalidInputIsA400WithoutEchoingIt() throws Exception {
        MockHttpServletResponse badName = call(post(base), Map.of("name", "prod eu<script>", "tier", "STAGING"), owner);
        assertError(badName, 400, "invalid_request");
        assertThat(badName.getContentAsString()).doesNotContain("script");
        MockHttpServletResponse badTier = call(post(base), Map.of("name", "x", "tier", "LIVE-ISH"), owner);
        assertError(badTier, 400, "invalid_request");
        assertThat(badTier.getContentAsString()).doesNotContain("LIVE-ISH");
        assertError(call(post(base), Map.of("name", "x"), owner), 400, "validation_failed");
        String env = id(call(post(base), Map.of("name", "x", "tier", "STAGING"), owner));
        assertError(call(patch(base + "/" + env), Map.of("tier", "PRODUCTION"), owner), 400, "validation_failed");
    }

    @Test
    void updatesAreVersionChecked() throws Exception {
        String env = id(call(post(base), Map.of("name", "stage", "tier", "STAGING"), owner));
        JsonNode updated = json(call(patch(base + "/" + env), Map.of("name", "stage-eu", "expectedVersion", 0), owner));
        assertThat(updated.get("name").asString()).isEqualTo("stage-eu");
        assertThat(updated.get("tier").asString()).isEqualTo("STAGING");
        assertThat(updated.get("version").asLong()).isEqualTo(1);

        MockHttpServletResponse stale = call(patch(base + "/" + env), Map.of("tier", "PRODUCTION", "expectedVersion", 0),
                owner);
        assertError(stale, 409, "version_conflict");
        assertThat(json(stale).get("currentVersion").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT tier FROM environments WHERE id = ?::uuid", String.class, env))
                .isEqualTo("STAGING");
    }

    @Test
    void archivingHidesFromTheDefaultListFreezesAndRecordsOnce() throws Exception {
        String env = id(call(post(base), Map.of("name", "old", "tier", "STAGING"), owner));
        assertThat(json(call(post(base + "/" + env + "/archive"), null, owner)).get("archived").asBoolean()).isTrue();
        ok(call(post(base + "/" + env + "/archive"), null, owner));   // idempotent

        assertThat(json(call(get(base), null, member))).isEmpty();
        assertThat(json(call(get(base + "?includeArchived=true"), null, member))).hasSize(1);
        assertError(call(patch(base + "/" + env), Map.of("tier", "PRODUCTION", "expectedVersion", 1), owner),
                409, "environment_archived");
        assertThat(count("SELECT count(*) FROM audit_events WHERE type = 'ENVIRONMENT_ARCHIVED' "
                + "AND resource_id = ?::uuid", env)).as("an idempotent repeat records nothing").isEqualTo(1);

        assertThat(json(call(post(base + "/" + env + "/restore"), null, owner)).get("archived").asBoolean()).isFalse();
        ok(call(patch(base + "/" + env), Map.of("tier", "PRODUCTION", "expectedVersion", 2), owner));
    }

    @Test
    void anArchivedProjectIsReadOnly() throws Exception {
        String env = id(call(post(base), Map.of("name", "prod", "tier", "PRODUCTION"), owner));
        ok(call(post("/projects/" + project + "/archive"), null, owner));
        assertError(call(post(base), Map.of("name", "new", "tier", "STAGING"), owner), 409, "project_archived");
        assertError(call(post(base + "/" + env + "/archive"), null, owner), 409, "project_archived");
        assertThat(json(call(get(base), null, member))).hasSize(1);
    }

    @Test
    void anEnvironmentOfAnotherProjectIsNotFoundHere() throws Exception {
        String other = id(call(post("/projects"), Map.of("organizationId", org, "name", "Q", "key", "OTH"), owner));
        String foreign = id(call(post("/projects/" + other + "/environments"), Map.of("name", "p", "tier", "STAGING"),
                owner));
        assertError(call(get(base + "/" + foreign), null, owner), 404, "environment_not_found");
        assertError(call(post(base + "/" + foreign + "/archive"), null, owner), 404, "environment_not_found");
        assertThat(count("SELECT count(*) FROM environments WHERE id = ?::uuid AND archived_at IS NULL", foreign))
                .isEqualTo(1);
    }

    @Test
    void theAuditTrailRecordsIdsAndTierButNeverTheName() throws Exception {
        String env = id(call(post(base), Map.of("name", "secret-codename", "tier", "STAGING"), owner));
        ok(call(patch(base + "/" + env), Map.of("tier", "PRODUCTION", "expectedVersion", 0), owner));
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT type, tenant_id, metadata::text AS metadata "
                + "FROM audit_events WHERE resource_id = ?::uuid ORDER BY occurred_at", env);
        assertThat(rows).extracting(r -> r.get("type")).containsExactly("ENVIRONMENT_CREATED", "ENVIRONMENT_UPDATED");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("tenant_id").toString()).isEqualTo(org);
            assertThat((String) r.get("metadata")).contains(project).doesNotContain("secret-codename");
        });
        assertThat((String) rows.get(1).get("metadata")).contains("PRODUCTION");
    }

    @Test
    void concurrentCreatesOfTheSameNameGiveOne201AndOne409() throws Exception {
        List<Integer> statuses = concurrently(2, i -> call(post(base), Map.of("name", "race", "tier", "STAGING"), owner)
                .getStatus());
        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
    }

    @Test
    void theLimitHoldsUnderConcurrentCreates() throws Exception {
        for (int i = 0; i < EnvironmentService.MAX_PER_PROJECT - 2; i++) {
            ok(call(post(base), Map.of("name", "e" + i, "tier", "DEVELOPMENT"), owner));
        }
        List<Integer> statuses = concurrently(6, i -> call(post(base), Map.of("name", "last" + i, "tier", "STAGING"),
                owner).getStatus());
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(2);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(4);
        assertThat(count("SELECT count(*) FROM environments WHERE project_id = ?::uuid", project))
                .isEqualTo(EnvironmentService.MAX_PER_PROJECT);
        assertError(call(post(base), Map.of("name", "one-more", "tier", "STAGING"), owner), 409,
                "environment_limit_reached");
    }

    @Test
    void managerDemotedWhileWaitingForProjectCannotCreateEnvironment() throws Exception {
        String email = "audit-admin-" + UUID.randomUUID() + "@example.com";
        String admin = login(email);
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", email, "role", "ADMIN"), owner));
        UUID adminId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            var request = transactions.execute(status -> {
                jdbc.queryForObject("SELECT id FROM projects WHERE id = ?::uuid FOR NO KEY UPDATE", UUID.class, project);
                var pending = pool.submit(() -> call(post(base), Map.of("name", "audit-race", "tier", "PRODUCTION"),
                        admin));
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                boolean waiting = false;
                while (!waiting && System.nanoTime() < deadline) {
                    jdbc.execute("SELECT pg_stat_clear_snapshot()");
                    waiting = jdbc.queryForObject("""
                            SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE wait_event_type = 'Lock'
                                AND query ILIKE '%archived_at IS NULL FOR NO KEY UPDATE%')
                            """, Boolean.class);
                    java.util.concurrent.locks.LockSupport.parkNanos(20_000_000L);
                }
                assertThat(waiting).as("request passed authorization and is waiting for project row").isTrue();
                jdbc.update("UPDATE organization_members SET role_id = (SELECT id FROM roles WHERE name = 'MEMBER') "
                        + "WHERE organization_id = ?::uuid AND user_id = ?", org, adminId);
                return pending;
            });
            int status = request.get(10, java.util.concurrent.TimeUnit.SECONDS).getStatus();
            assertThat(status).isEqualTo(403);
        }
    }

    // --- helpers

    private interface Request {
        int run(int i) throws Exception;
    }

    private static List<Integer> concurrently(int n, Request request) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    go.await();
                    return request.run(index);
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private int count(String sql, String id) {
        return jdbc.queryForObject(sql, Integer.class, id);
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
