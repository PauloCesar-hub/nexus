package com.nexus.api.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.util.ArrayList;
import java.util.HashMap;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 9.4 / ADR-047: Prometheus alerts -> Alertmanager webhook -> incidents in the operations project. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AlertmanagerWebhookIntegrationTest extends AbstractPostgresIntegrationTest {

    static final String TOKEN = "test-alertmanager-token-" + UUID.randomUUID();
    static final UUID OPS_ORG = UUID.fromString("00000000-0000-4000-8000-0000000a1e47");
    static final UUID OPS_PROJECT = UUID.fromString("00000000-0000-4000-8000-0000000b1e47");

    @DynamicPropertySource
    static void alerting(DynamicPropertyRegistry registry) {
        registry.add("nexus.alerting.webhook-token", () -> TOKEN);
        registry.add("nexus.alerting.organization-id", OPS_ORG::toString);
        registry.add("nexus.alerting.project-id", OPS_PROJECT::toString);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void operationsProject() {
        jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, 'Ops', 'nexus-ops') ON CONFLICT DO NOTHING",
                OPS_ORG);
        jdbc.update("INSERT INTO projects (id, organization_id, name, key) VALUES (?, ?, 'Platform', 'OPS') "
                + "ON CONFLICT DO NOTHING", OPS_PROJECT, OPS_ORG);
    }

    @Test
    void aFiringAlertOpensOneIncidentInTheOperationsProject() throws Exception {
        String fp = fingerprint();
        JsonNode first = deliver(TOKEN, alert("firing", fp, "critical"));
        assertThat(first.get(0).get("action").asString()).isEqualTo("OPENED");
        String incident = first.get(0).get("incidentId").asString();

        Map<String, Object> row = jdbc.queryForMap("SELECT project_id, source, severity, status, title, opened_by, "
                + "alert_fingerprint FROM incidents WHERE id = ?::uuid", incident);
        assertThat(row.get("project_id")).isEqualTo(OPS_PROJECT);
        assertThat(row).containsEntry("source", "ALERTMANAGER").containsEntry("severity", "SEV1")
                .containsEntry("status", "OPEN").containsEntry("alert_fingerprint", fp)
                .containsEntry("title", "NexusHighErrorRate: 5xx ratio above 5%");
        assertThat(row.get("opened_by")).isNull();
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM audit_events WHERE type = 'INCIDENT_OPENED' "
                + "AND resource_id = ?::uuid", UUID.class, incident)).isEqualTo(OPS_ORG);

        JsonNode again = deliver(TOKEN, alert("firing", fp, "critical"));   // Alertmanager re-sends (repeat_interval)
        assertThat(again.get(0).get("action").asString()).isEqualTo("ALREADY_OPEN");
        assertThat(again.get(0).get("incidentId").asString()).isEqualTo(incident);
        assertThat(count("SELECT count(*) FROM incidents WHERE alert_fingerprint = ?", fp)).isEqualTo(1);
    }

    @Test
    void aResolvedAlertIsANoteNotAResolutionAndPeopleResolve() throws Exception {
        String fp = fingerprint();
        String incident = deliver(TOKEN, alert("firing", fp, "warning")).get(0).get("incidentId").asString();
        JsonNode resolved = deliver(TOKEN, alert("resolved", fp, "warning"));
        assertThat(resolved.get(0).get("action").asString()).isEqualTo("NOTED_RESOLVED");
        assertThat(jdbc.queryForObject("SELECT status FROM incidents WHERE id = ?::uuid", String.class, incident))
                .as("people resolve incidents (ADR-040)").isEqualTo("OPEN");
        assertThat(count("SELECT count(*) FROM incident_timeline WHERE incident_id = ?::uuid AND kind = 'NOTE' "
                + "AND note LIKE 'The alert resolved at the source%'", incident)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT severity FROM incidents WHERE id = ?::uuid", String.class, incident))
                .isEqualTo("SEV3");

        // A person resolves it; the next firing of the same alert is a NEW incident (a recurrence).
        jdbc.update("UPDATE incidents SET status = 'RESOLVED', resolved_at = now() WHERE id = ?::uuid", incident);
        JsonNode recurrence = deliver(TOKEN, alert("firing", fp, "warning"));
        assertThat(recurrence.get(0).get("action").asString()).isEqualTo("OPENED");
        assertThat(recurrence.get(0).get("incidentId").asString()).isNotEqualTo(incident);
        assertThat(deliver(TOKEN, alert("resolved", fingerprint(), "warning")).get(0).get("action").asString())
                .as("resolved with nothing open").isEqualTo("IGNORED");
    }

    @Test
    void concurrentDeliveriesOfOneAlertOpenOneIncident() throws Exception {
        String fp = fingerprint();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<JsonNode>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return deliver(TOKEN, alert("firing", fp, "high"));
                }));
            }
            go.countDown();
            List<String> actions = new ArrayList<>();
            for (Future<JsonNode> r : results) {
                actions.add(r.get().get(0).get("action").asString());
            }
            assertThat(actions).containsOnlyOnce("OPENED");
            assertThat(count("SELECT count(*) FROM incidents WHERE alert_fingerprint = ?", fp)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void withoutTheRightTokenNothingIsWritten() throws Exception {
        int before = count("SELECT count(*) FROM incidents WHERE project_id = ?", OPS_PROJECT);
        String body = objectMapper.writeValueAsString(Map.of("alerts", List.of(alert("firing", fingerprint(), "critical"))));
        for (String header : new String[] {null, "NexusWebhook wrong", "Basic " + TOKEN, "NexusWebhook " + TOKEN + "x", "Bearer " + TOKEN}) {
            var request = post("/integrations/alertmanager").contentType(MediaType.APPLICATION_JSON).content(body);
            if (header != null) {
                request.header(HttpHeaders.AUTHORIZATION, header);
            }
            MockHttpServletResponse r = mockMvc.perform(request).andReturn().getResponse();
            assertThat(r.getStatus()).as(String.valueOf(header)).isEqualTo(401);
            assertThat(r.getContentAsString()).doesNotContain(TOKEN);
        }
        assertThat(count("SELECT count(*) FROM incidents WHERE project_id = ?", OPS_PROJECT)).isEqualTo(before);
    }

    @Test
    void malformedFingerprintsAreIgnoredAndHugePayloadsRejected() throws Exception {
        assertThat(deliver(TOKEN, alert("firing", "not-hex!", "critical")).get(0).get("action").asString())
                .isEqualTo("IGNORED");
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            many.add(alert("firing", fingerprint(), "critical"));
        }
        MockHttpServletResponse r = mockMvc.perform(post("/integrations/alertmanager")
                .header(HttpHeaders.AUTHORIZATION, "NexusWebhook " + TOKEN).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("alerts", many)))).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(400);
    }

    // --- helpers

    private static String fingerprint() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private static Map<String, Object> alert(String status, String fingerprint, String severity) {
        Map<String, Object> a = new HashMap<>();
        a.put("status", status);
        a.put("fingerprint", fingerprint);
        a.put("labels", Map.of("alertname", "NexusHighErrorRate", "severity", severity));
        a.put("annotations", Map.of("summary", "5xx ratio above 5%"));
        return a;
    }

    private JsonNode deliver(String token, Map<String, Object> alert) throws Exception {
        MockHttpServletResponse r = mockMvc.perform(post("/integrations/alertmanager")
                .header(HttpHeaders.AUTHORIZATION, "NexusWebhook " + token).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("version", "4", "status", "firing",
                        "alerts", List.of(alert))))).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        return objectMapper.readTree(r.getContentAsString()).get("results");
    }

    private int count(String sql, Object arg) {
        return jdbc.queryForObject(sql, Integer.class, arg);
    }
}
