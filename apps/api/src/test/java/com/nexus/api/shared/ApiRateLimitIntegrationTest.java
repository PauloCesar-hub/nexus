package com.nexus.api.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 7.2 / ADR-036: per-user and per-tenant limits on the real stack,
 * stored in Redis. Budgets refill at 1 token per 1000 s: within a test,
 * nothing comes back.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ApiRateLimitIntegrationTest extends AbstractPostgresIntegrationTest {

    static final int USER_BUDGET = 30;
    static final int TENANT_BUDGET = 12;

    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void limits(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("nexus.rate-limit.store", () -> "redis");
        registry.add("nexus.rate-limit.user.capacity", () -> USER_BUDGET);
        registry.add("nexus.rate-limit.user.refill-per-second", () -> 0.001);
        registry.add("nexus.rate-limit.tenant.capacity", () -> TENANT_BUDGET);
        registry.add("nexus.rate-limit.tenant.refill-per-second", () -> 0.001);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MeterRegistry meters;

    @Test
    void aUserOverTheirBudgetGets429WithRetryAfterAndOthersAreUnaffected() throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        String user = login(email);
        for (int i = 0; i < USER_BUDGET; i++) {
            assertThat(call(get("/me"), null, user).getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse refused = call(get("/me"), null, user);
        assertRateLimited(refused);
        assertThat(call(get("/me"), null, login("v-" + UUID.randomUUID() + "@example.com")).getStatus())
                .isEqualTo(200);
        assertThat(redis.hasKey("nexus:rl:user:" + userId(email))).as("the budget lives in Redis").isTrue();
    }

    @Test
    void aRequestRefusedPerUserReservesNoIdempotencyKey() throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        String user = login(email);
        for (int i = 0; i < USER_BUDGET; i++) {
            call(get("/me"), null, user);
        }
        MockHttpServletResponse refused = call(post("/organizations").header("Idempotency-Key", "k-1"),
                Map.of("name", "A", "slug", slug()), user);
        assertRateLimited(refused);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_keys WHERE user_id = ?", Integer.class,
                userId(email))).isZero();
    }

    /** The point of limiting before idempotency (+15 < +20): a refused request costs the database nothing extra. */
    @Test
    void aRefusedRequestNeverReachesTheDatabaseEvenWithAnIdempotencyKey() throws Exception {
        String user = login("u-" + UUID.randomUUID() + "@example.com");
        for (int i = 0; i < USER_BUDGET; i++) {
            call(get("/me"), null, user);
        }
        long plain = connectionsUsedBy(() -> assertRateLimited(call(post("/organizations"),
                Map.of("name", "A", "slug", slug()), user)));
        long idempotent = connectionsUsedBy(() -> assertRateLimited(call(post("/organizations")
                .header("Idempotency-Key", "k-2"), Map.of("name", "A", "slug", slug()), user)));
        assertThat(idempotent).as("no reservation, no transaction").isEqualTo(plain);
    }

    @Test
    void aTenantOverItsBudgetGets429ForEveryMemberButOtherTenantsAreUnaffected() throws Exception {
        Tenant acme = tenant();
        Tenant other = tenant();
        int allowed = exhaust(acme);
        assertThat(allowed).isLessThan(TENANT_BUDGET);   // setup spent part of it: every granted request counts
        assertRateLimited(call(get("/issues/" + acme.issue), null, acme.owner));   // the owner too: same tenant
        assertThat(call(get("/issues/" + other.issue), null, other.member).getStatus()).isEqualTo(200);
    }

    /** Tenant escape (ADR-022/036): requests that are DENIED must not spend the victim's budget. */
    @Test
    void outsidersCannotSpendAnotherTenantsBudget() throws Exception {
        Tenant victim = tenant();
        Tenant attacker = tenant();
        for (int i = 0; i < USER_BUDGET - 5; i++) {
            assertThat(call(get("/issues/" + victim.issue), null, attacker.member).getStatus()).isEqualTo(404);
        }
        assertThat(call(get("/organizations/" + victim.org + "/members"), null, attacker.member).getStatus())
                .isEqualTo(404);
        for (int i = 0; i < 5; i++) {
            assertThat(call(get("/issues/" + victim.issue), null, victim.member).getStatus())
                    .as("the victim's budget is intact").isEqualTo(200);
        }
    }

    /** A 429 is transient: inside an idempotent write it commits nothing and is NOT stored for replay. */
    @Test
    void aTenant429InsideAnIdempotentWriteCommitsNothingAndIsNotReplayed() throws Exception {
        Tenant acme = tenant();
        exhaust(acme);
        String title = "after-limit-" + UUID.randomUUID();
        MockHttpServletResponse refused = call(post("/issues").header("Idempotency-Key", "write-1"),
                Map.of("projectId", acme.project, "title", title), acme.member);
        assertRateLimited(refused);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issues WHERE title = ?", Integer.class, title)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_keys WHERE idempotency_key = 'write-1' "
                + "AND user_id = ?", Integer.class, acme.memberId)).as("key released, not stored").isZero();
    }

    // --- helpers

    private interface Call {
        void run() throws Exception;
    }

    private long connectionsUsedBy(Call call) throws Exception {
        Timer usage = meters.find("hikaricp.connections.usage").timer();
        assertThat(usage).as("Hikari metrics").isNotNull();
        long before = usage.count();
        call.run();
        return usage.count() - before;
    }

    private record Tenant(String org, String project, String issue, String owner, String member, UUID memberId) {
    }

    private Tenant tenant() throws Exception {
        String owner = login("o-" + UUID.randomUUID() + "@example.com");
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        String member = login(memberEmail);
        String org = id(call(post("/organizations"), Map.of("name", "A", "slug", slug()), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "RLT",
                "visibility", "ORGANIZATION"), owner));
        String issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
        return new Tenant(org, project, issue, owner, member, userId(memberEmail));
    }

    /** Reads as the member until the tenant is refused; returns how many were allowed. */
    private int exhaust(Tenant tenant) throws Exception {
        for (int allowed = 0; allowed <= TENANT_BUDGET; allowed++) {
            MockHttpServletResponse r = call(get("/issues/" + tenant.issue), null, tenant.member);
            if (r.getStatus() == 429) {
                assertRateLimited(r);
                return allowed;
            }
            assertThat(r.getStatus()).isEqualTo(200);
        }
        throw new AssertionError("the tenant was never limited");
    }

    private void assertRateLimited(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(r.getHeader(HttpHeaders.RETRY_AFTER))).isPositive();
        assertThat(objectMapper.readTree(r.getContentAsString()).get("error").asString()).isEqualTo("rate_limited");
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private static String slug() {
        return "rl-" + UUID.randomUUID().toString().substring(0, 8);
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
