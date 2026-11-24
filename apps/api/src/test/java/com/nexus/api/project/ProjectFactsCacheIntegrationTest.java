package com.nexus.api.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManagerFactory;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 6.3 / ADR-033: cached project facts - fewer statements, never stale after a write. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureMockMvc
class ProjectFactsCacheIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private MeterRegistry meters;

    private String owner;
    private String member;
    private String org;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("o-" + UUID.randomUUID() + "@example.com");
        String memberEmail = "m-" + UUID.randomUUID() + "@example.com";
        member = login(memberEmail);
        org = id(call(post("/organizations"), Map.of("name", "C", "slug", "c-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        ok(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner));
    }

    @Test
    void aWarmCacheSavesTheProjectReadOnEveryIssueRequest() throws Exception {
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "CHE",
                "visibility", "ORGANIZATION"), owner));
        String issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        evict(project);   // start cold: one read loads the facts, the next is served from the cache
        stats.clear();
        ok(call(get("/issues/" + issue), null, member));
        long cold = stats.getPrepareStatementCount();
        stats.clear();
        ok(call(get("/issues/" + issue), null, member));
        long warm = stats.getPrepareStatementCount();

        LoggerFactory.getLogger(getClass()).info("GET /issues/{id}: {} statements cold, {} warm", cold, warm);
        assertThat(warm).as("the project row is no longer read").isEqualTo(cold - 1);
        assertThat(meters.counter("nexus.cache.requests", "cache", "project-facts", "result", "hit").count())
                .isPositive();
    }

    @Test
    void turningAProjectPrivateTakesEffectImmediatelyDespiteTheCache() throws Exception {
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "PRV",
                "visibility", "ORGANIZATION"), owner));
        String issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
        assertThat(call(get("/issues/" + issue), null, member).getStatus()).isEqualTo(200);   // cache now warm
        assertThat(call(get("/issues/" + issue), null, member).getStatus()).isEqualTo(200);

        ok(call(patch("/projects/" + project + "/visibility"), Map.of("visibility", "PRIVATE"), owner));

        assertThat(call(get("/issues/" + issue), null, member).getStatus())
                .as("no stale access window after the write").isEqualTo(404);
    }

    @Test
    void archivingIsSeenImmediatelyByTheCachedRef() throws Exception {
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "ARC",
                "visibility", "ORGANIZATION"), owner));
        String issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner));
        ok(call(get("/issues/" + issue), null, member));
        ok(call(post("/projects/" + project + "/archive"), null, owner));
        assertThat(call(post("/issues"), Map.of("projectId", project, "title", "t2"), owner).getStatus())
                .isEqualTo(409);
    }

    // --- helpers

    @Autowired
    private com.nexus.api.project.application.service.ProjectAccessService projectAccess;

    private void evict(String project) {
        projectAccess.factsChanged(UUID.fromString(project));
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "C"), null);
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
