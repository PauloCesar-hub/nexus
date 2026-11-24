package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 3.3 / ADR-022: every request that is GRANTED access to an
 * organization's data runs in that tenant (also in the log MDC); denied and
 * tenant-less requests have none; nothing leaks into the next request.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class TenantContextIntegrationTest extends AbstractPostgresIntegrationTest {

    /** What the request looked like at the END of handling (after the controller, before the filter's cleanup). */
    record Seen(String tenant, String mdcTenant, String mdcUser) {
    }

    static final Map<String, Seen> SEEN = new ConcurrentHashMap<>();

    @TestConfiguration
    static class Probe implements WebMvcConfigurer {
        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(new HandlerInterceptor() {
                @Override
                public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                            Exception ex) {
                    SEEN.put(request.getMethod() + " " + request.getRequestURI(), new Seen(
                            TenantContext.current().map(UUID::toString).orElse(null),
                            MDC.get(TenantContext.MDC_KEY), MDC.get("user_id")));
                }
            });
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String owner;
    private String ownerId;
    private String org;
    private String project;
    private String issue;

    @BeforeEach
    void setUp() throws Exception {
        SEEN.clear();
        String email = "t-" + UUID.randomUUID() + "@example.com";
        owner = login(email);
        ownerId = json(call(get("/me"), null, owner)).get("userId").asString();
        org = json(call(post("/organizations"), Map.of("name", "T", "slug", "t-" + suffix()), owner)).get("id").asString();
        project = json(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "TEN"), owner))
                .get("id").asString();
        issue = json(call(post("/issues"), Map.of("projectId", project, "title", "x"), owner)).get("id").asString();
        SEEN.clear();
    }

    @Test
    void theTenantIsTheOrganizationOfTheAddressedResourceWhateverThePathLooksLike() throws Exception {
        for (String path : new String[] {"/organizations/" + org, "/projects/" + project,
                "/projects/" + project + "/issues", "/issues/" + issue, "/organizations/" + org + "/issues/TEN-1"}) {
            assertThat(call(get(path), null, owner).getStatus()).as(path).isEqualTo(200);
            assertThat(SEEN.get("GET " + path)).as(path).isEqualTo(new Seen(org, org, ownerId));
        }
    }

    @Test
    void writesRunInTheTenantToo() throws Exception {
        assertThat(call(post("/issues/" + issue + "/comments"), Map.of("body", "hi"), owner).getStatus())
                .isEqualTo(201);
        assertThat(SEEN.get("POST /issues/" + issue + "/comments").tenant()).isEqualTo(org);
    }

    @Test
    void deniedAndTenantLessRequestsHaveNoTenant() throws Exception {
        String stranger = login("s-" + UUID.randomUUID() + "@example.com");
        String strangerId = json(call(get("/me"), null, stranger)).get("userId").asString();

        assertThat(call(get("/issues/" + issue), null, stranger).getStatus()).isEqualTo(404);
        assertThat(SEEN.get("GET /issues/" + issue)).isEqualTo(new Seen(null, null, strangerId));

        assertThat(call(get("/me"), null, owner).getStatus()).isEqualTo(200);
        assertThat(SEEN.get("GET /me")).isEqualTo(new Seen(null, null, ownerId));
    }

    @Test
    void nothingLeaksIntoTheNextRequestOnTheSameThread() throws Exception {
        // MockMvc runs every request on THIS thread - exactly the pooled-thread reuse case.
        assertThat(call(get("/issues/" + issue), null, owner).getStatus()).isEqualTo(200);
        assertThat(TenantContext.current()).isEmpty();
        assertThat(MDC.get(TenantContext.MDC_KEY)).isNull();
        assertThat(MDC.get("user_id")).isNull();
        assertThat(CurrentPrincipalHolder.get()).isEmpty();

        assertThat(call(get("/me"), null, owner).getStatus()).isEqualTo(200);
        assertThat(SEEN.get("GET /me").tenant()).isNull();
    }

    @Test
    void aFailingRequestIsCleanedUpToo() throws Exception {
        // Tenant entered, then the handler fails (stale version -> 409): cleanup must still run.
        assertThat(call(patch("/issues/" + issue + "/status"),
                Map.of("status", "IN_PROGRESS", "expectedVersion", 99), owner).getStatus()).isEqualTo(409);
        assertThat(SEEN.get("PATCH /issues/" + issue + "/status").tenant()).isEqualTo(org);
        assertThat(TenantContext.current()).isEmpty();
        assertThat(MDC.get(TenantContext.MDC_KEY)).isNull();
    }

    @Test
    void anInvalidTokenLeavesNoUserInTheMdc() throws Exception {
        assertThat(call(get("/me"), null, "Bearer not.a.token").getStatus()).isEqualTo(401);
        assertThat(MDC.get("user_id")).isNull();
    }

    // --- helpers

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "T"), null);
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

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
        return objectMapper.readTree(r.getContentAsString());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
