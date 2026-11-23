package com.nexus.api.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Two managers changing a project's visibility at once: 200/409, never a 500 (ADR-014). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class VisibilityConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @RepeatedTest(10)
    void concurrentVisibilityChangesNeverFailWith500() throws Exception {
        String owner = login("o");
        UUID org = UUID.fromString(send("POST", "/organizations",
                Map.of("name", "C", "slug", "c-" + UUID.randomUUID().toString().substring(0, 8)), owner).get("id").asString());
        UUID project = UUID.fromString(send("POST", "/projects",
                Map.of("organizationId", org, "name", "P", "key", "PRJ", "visibility", "ORGANIZATION"), owner)
                .get("id").asString());

        CyclicBarrier startLine = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = List.of("PRIVATE", "PRIVATE").stream().map(v -> pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return exchange("PATCH", "/projects/" + project + "/visibility", Map.of("visibility", v), owner)
                        .statusCode();
            })).toList();
            for (Future<Integer> r : results) {
                assertThat(r.get(30, TimeUnit.SECONDS)).isIn(200, 409);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(send("GET", "/projects/" + project, null, owner).get("visibility").asString()).isEqualTo("PRIVATE");
    }

    private String login(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", name), null);
        return "Bearer " + send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .get("accessToken").asString();
    }

    private JsonNode send(String method, String path, Object body, String bearer) throws Exception {
        HttpResponse<String> response = exchange(method, path, body, bearer);
        assertThat(response.statusCode()).as("%s %s -> %s", method, path, response.body()).isBetween(200, 299);
        return objectMapper.readTree(response.body());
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
