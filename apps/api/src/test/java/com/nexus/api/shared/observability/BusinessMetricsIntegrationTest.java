package com.nexus.api.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 9.5 / ADR-048: business events after commit only; API errors by code; no ids in tags. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class BusinessMetricsIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Pattern UUID_LIKE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void aCommittedActionCountsAndARolledBackOneDoesNot() throws Exception {
        double before = business("IssueCreated");
        String bearer = login("bm-" + UUID.randomUUID() + "@example.com");
        String project = project(bearer);
        ok(call(post("/issues"), Map.of("projectId", project, "title", "counted"), bearer));
        assertThat(business("IssueCreated")).isEqualTo(before + 1);

        // Published inside a transaction that then rolls back: not a business fact.
        transactions.executeWithoutResult(status -> {
            events.publishEvent(new IssueCreated(UUID.randomUUID(), UUID.randomUUID(), "never happened", Instant.now()));
            status.setRollbackOnly();
        });
        assertThat(business("IssueCreated")).isEqualTo(before + 1);
    }

    @Test
    void conflictsAndLoginFailuresAreCountedByCode() throws Exception {
        double conflicts = errors("409", "version_conflict");
        double badLogins = errors("401", "invalid_credentials");
        String bearer = login("bm-" + UUID.randomUUID() + "@example.com");
        String project = project(bearer);
        String issue = id(call(post("/issues"), Map.of("projectId", project, "title", "t"), bearer));
        MockHttpServletResponse stale = call(patch("/issues/" + issue + "/status"),
                Map.of("status", "DONE", "expectedVersion", 99), bearer);
        assertThat(stale.getStatus()).isEqualTo(409);
        call(post("/auth/login"), Map.of("email", "nobody-" + UUID.randomUUID() + "@example.com",
                "password", "wrong-password-1"), null);

        assertThat(errors("409", "version_conflict")).isEqualTo(conflicts + 1);
        assertThat(errors("401", "invalid_credentials")).isEqualTo(badLogins + 1);
    }

    @Test
    void noBusinessOrErrorTagEverCarriesAnId() throws Exception {
        String bearer = login("bm-" + UUID.randomUUID() + "@example.com");
        call(post("/issues"), Map.of("projectId", project(bearer), "title", "x"), bearer);
        for (Meter meter : meters.getMeters()) {
            String name = meter.getId().getName();
            if (name.equals("nexus.business.events") || name.equals("nexus.api.errors")) {
                meter.getId().getTags().forEach(tag -> assertThat(UUID_LIKE.matcher(tag.getValue()).find())
                        .as("%s %s=%s", name, tag.getKey(), tag.getValue()).isFalse());
            }
        }
    }

    private double business(String type) {
        Counter c = meters.find("nexus.business.events").tag("type", type).counter();
        return c == null ? 0 : c.count();
    }

    private double errors(String status, String code) {
        Counter c = meters.find("nexus.api.errors").tag("status", status).tag("code", code).counter();
        return c == null ? 0 : c.count();
    }

    private String project(String bearer) throws Exception {
        String org = id(call(post("/organizations"), Map.of("name", "B", "slug", "bm-" + UUID.randomUUID().toString()
                .substring(0, 8)), bearer));
        return id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "BIZ"), bearer));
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
