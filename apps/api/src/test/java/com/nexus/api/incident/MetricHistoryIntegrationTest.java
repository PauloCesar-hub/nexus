package com.nexus.api.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.incident.application.query.IncidentDigest;
import com.nexus.api.incident.application.query.MetricSeries;
import com.nexus.api.incident.application.query.MetricsOverview;
import com.nexus.api.incident.domain.repository.MetricHistory;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.ObjectMapper;

/**
 * ADR-052 against a REAL Mimir (the compose config): samples pushed through the API come
 * back as values, and only inside their tenant (organization) AND their project.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class MetricHistoryIntegrationTest extends AbstractPostgresIntegrationTest {

    static final GenericContainer<?> MIMIR = new GenericContainer<>("grafana/mimir:3.2.6")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("..", "..", "infra", "mimir", "mimir.yaml")),
                    "/etc/mimir.yaml")
            .withCommand("-config.file=/etc/mimir.yaml")
            .withExposedPorts(9009)
            .waitingFor(Wait.forHttp("/ready").forPort(9009).withStartupTimeout(Duration.ofMinutes(2)));

    static {
        MIMIR.start();
    }

    @DynamicPropertySource
    static void mimir(DynamicPropertyRegistry registry) {
        registry.add("nexus.metrics.history.store", () -> "mimir");
        registry.add("nexus.metrics.history.mimir.url", () -> "http://" + MIMIR.getHost() + ":"
                + MIMIR.getMappedPort(9009));
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private IncidentDigest digest;
    @Autowired
    private MetricHistory history;

    private String alice;
    private UUID aliceId;
    private String bob;
    private UUID bobId;
    private String org;
    private String project;
    private String sibling;
    private String elsewhere;
    private String production;

    @BeforeEach
    void setUp() throws Exception {
        String aliceEmail = "a-" + UUID.randomUUID() + "@example.com";
        alice = login(aliceEmail);
        aliceId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, aliceEmail);
        String bobEmail = "b-" + UUID.randomUUID() + "@example.com";
        bob = login(bobEmail);
        bobId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, bobEmail);
        org = id(call(post("/organizations"), Map.of("name", "A", "slug", "mh-" + UUID.randomUUID()
                .toString().substring(0, 8)), alice));
        project = newProject(org, "MHA", alice);
        sibling = newProject(org, "MHS", alice);
        production = id(call(post("/projects/" + project + "/environments"), Map.of("name", "production", "tier",
                "PRODUCTION"), alice));
        String otherOrg = id(call(post("/organizations"), Map.of("name", "B", "slug", "mh-" + UUID.randomUUID()
                .toString().substring(0, 8)), bob));
        elsewhere = newProject(otherOrg, "MHB", bob);
    }

    @Test
    void samplesComeBackAsValuesOnlyInTheirTenantAndProject() throws Exception {
        sample(project, alice, "http.error_rate", "2", production);
        sample(project, alice, "http.error_rate", "8", production);
        sample(project, alice, "http.error_rate", "5", null);
        sample(sibling, alice, "http.error_rate", "900", null);       // same org, other project
        sample(elsewhere, bob, "http.error_rate", "777", null);       // other org, same metric name

        List<MetricSeries> series = awaitSeries(project, "http.error_rate", 2, 3);
        assertThat(series).as("Mimir never answered with the samples").isNotEmpty();

        MetricSeries prod = series.stream().filter(s -> production.equals(String.valueOf(s.environmentId())))
                .findFirst().orElseThrow();
        assertThat(prod.samples()).isEqualTo(2);
        assertThat(prod.min()).isEqualTo(2.0);
        assertThat(prod.max()).isEqualTo(8.0);
        assertThat(prod.last()).isEqualTo(8.0);
        assertThat(prod.avg()).isEqualTo(5.0);
        MetricSeries noEnvironment = series.stream().filter(s -> s.environmentId() == null).findFirst().orElseThrow();
        assertThat(noEnvironment.last()).isEqualTo(5.0);
        assertThat(series).extracting(MetricSeries::max).doesNotContain(900.0, 777.0);
    }

    @Test
    void aRuleWatchedMetricIsReportedWithItsRule() throws Exception {
        ok(call(post("/projects/" + project + "/alert-rules"), Map.of("metric", "latency_ms", "comparator", "GT",
                "threshold", 500, "severity", "SEV2"), alice));
        sample(project, alice, "latency_ms", "120", null);

        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        MetricsOverview overview;
        do {
            overview = digest.metrics(UUID.fromString(project), aliceId, null, "1h").orElseThrow();
            if (overview.valuesAvailable() && !overview.series().isEmpty()) {
                break;
            }
            Thread.sleep(500);
        } while (System.nanoTime() < deadline);

        assertThat(overview.valuesAvailable()).isTrue();
        assertThat(overview.rules()).extracting(r -> r.metric()).containsExactly("latency_ms");
        assertThat(overview.series()).singleElement().satisfies(s -> assertThat(s.last()).isEqualTo(120.0));
    }

    @Test
    void anotherOrganizationsUserReadsNothingThroughTheDigest() throws Exception {
        sample(project, alice, "queue_depth", "3", null);
        awaitSeries(project, "queue_depth", 1, 1);

        assertThat(digest.metrics(UUID.fromString(project), bobId, "queue_depth", "1h")).isEmpty();
    }

    @Test
    void anOlderSampleCanArriveAfterANewerOneForTheSameSeries() throws Exception {
        UUID organizationId = UUID.fromString(org);
        UUID projectId = UUID.fromString(project);
        Instant newest = Instant.now().minusSeconds(1);
        history.record(organizationId, projectId, null, "ordered", BigDecimal.TEN, newest);
        history.record(organizationId, projectId, null, "ordered", BigDecimal.ONE, newest.minusSeconds(1));

        assertThat(awaitSeries(project, "ordered", 1, 2)).singleElement().satisfies(series -> {
            assertThat(series.samples()).isEqualTo(2);
            assertThat(series.last()).isEqualTo(10.0);
            assertThat(series.min()).isEqualTo(1.0);
        });
    }

    private List<MetricSeries> awaitSeries(String projectId, String metric, int expectedSeries, long expectedSamples)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        List<MetricSeries> series = List.of();
        while (System.nanoTime() < deadline) {
            MetricsOverview overview = digest.metrics(UUID.fromString(projectId), aliceId, metric, "1h").orElseThrow();
            series = overview.series();     // a just-started Mimir may answer "unavailable" for a few seconds
            long total = series.stream().mapToLong(MetricSeries::samples).sum();
            if (series.size() >= expectedSeries && total >= expectedSamples) {
                return series;
            }
            Thread.sleep(500);
        }
        return series;
    }

    private void sample(String projectId, String bearer, String metric, String value, String environment)
            throws Exception {
        Map<String, Object> body = environment == null ? Map.of("metric", metric, "value", value)
                : Map.of("metric", metric, "value", value, "environmentId", environment);
        ok(call(post("/projects/" + projectId + "/metric-samples"), body, bearer));
        Thread.sleep(5);   // distinct timestamps
    }

    private String newProject(String organization, String key, String bearer) throws Exception {
        return id(call(post("/projects"), Map.of("organizationId", organization, "name", key, "key", key,
                "visibility", "ORGANIZATION"), bearer));
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "A"), null);
        return "Bearer " + objectMapper.readTree(call(post("/auth/login"), Map.of("email", email, "password",
                "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, String bearer)
            throws Exception {
        request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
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
