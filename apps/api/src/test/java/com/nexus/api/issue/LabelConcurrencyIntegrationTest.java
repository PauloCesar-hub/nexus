package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.issue.domain.repository.LabelRepository;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ADR-016: attaching the same label from many clients at once is idempotent - all 204, one row, no 500. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LabelConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final int CLIENTS = 10;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LabelRepository labels;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void rejectsSavingAStaleLabel() throws Exception {
        String email = "label-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "L"), null);
        String bearer = "Bearer " + send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .get("accessToken").asString();
        String org = send("POST", "/organizations",
                Map.of("name", "L", "slug", "l-" + UUID.randomUUID().toString().substring(0, 8)), bearer).get("id").asString();
        String project = send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "LBL"), bearer)
                .get("id").asString();
        Label created = labels.save(Label.create(UUID.fromString(project), "Bug", null));
        Label first = labels.findById(created.id()).orElseThrow();
        Label stale = labels.findById(created.id()).orElseThrow();

        first.update("Incident", null);
        labels.save(first);

        stale.update(null, "#FFFFFF");
        assertThatThrownBy(() -> labels.save(stale)).isInstanceOf(OptimisticLockingFailureException.class);
        Label current = labels.findById(created.id()).orElseThrow();
        assertThat(current.name()).isEqualTo("Incident");
        assertThat(current.color()).isEqualTo("#999999");
    }

    @RepeatedTest(5)
    void sameLabelAttachedConcurrentlyEndsAsExactlyOneRow() throws Exception {
        String email = "lc-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "L"), null);
        String bearer = "Bearer " + send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .get("accessToken").asString();
        String org = send("POST", "/organizations",
                Map.of("name", "L", "slug", "l-" + UUID.randomUUID().toString().substring(0, 8)), bearer).get("id").asString();
        String project = send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "LBL"), bearer)
                .get("id").asString();
        String issue = send("POST", "/issues", Map.of("projectId", project, "title", "I"), bearer).get("id").asString();
        String label = send("POST", "/projects/" + project + "/labels", Map.of("name", "Bug"), bearer).get("id").asString();

        CyclicBarrier startLine = new CyclicBarrier(CLIENTS);
        ExecutorService pool = Executors.newFixedThreadPool(CLIENTS);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < CLIENTS; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return exchange("POST", "/issues/" + issue + "/labels/" + label, null, bearer).statusCode();
                }));
            }
            for (Future<Integer> f : futures) {
                assertThat(f.get(30, TimeUnit.SECONDS)).isEqualTo(204);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_label_assignments WHERE issue_id = ?::uuid",
                Integer.class, issue)).isEqualTo(1);
    }

    private JsonNode send(String method, String path, Object body, String bearer) throws Exception {
        HttpResponse<String> r = exchange(method, path, body, bearer);
        assertThat(r.statusCode()).as("%s %s -> %s", method, path, r.body()).isBetween(200, 299);
        return objectMapper.readTree(r.body());
    }

    private HttpResponse<String> exchange(String method, String path, Object body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
