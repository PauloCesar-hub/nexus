package com.nexus.api.issue;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ADR-018: N clients creating issues in ONE project at the same instant get
 * N distinct, gap-free numbers 1..N - never a duplicate, never a 500.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IssueNumberConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(IssueNumberConcurrencyIntegrationTest.class);
    private static final int CLIENTS = 10;
    private static final int BURST_CLIENTS = 64;

    private record Creation(String project, int number, long elapsedNanos) {
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @RepeatedTest(5)
    void simultaneousCreationsGetDistinctConsecutiveNumbers() throws Exception {
        String email = "n-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "N"), null);
        String bearer = "Bearer " + send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .get("accessToken").asString();
        String org = send("POST", "/organizations",
                Map.of("name", "N", "slug", "n-" + UUID.randomUUID().toString().substring(0, 8)), bearer).get("id").asString();
        String project = send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "RACE"), bearer)
                .get("id").asString();

        CyclicBarrier startLine = new CyclicBarrier(CLIENTS);
        ExecutorService pool = Executors.newFixedThreadPool(CLIENTS);
        List<Integer> numbers = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < CLIENTS; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return exchange("POST", "/issues", Map.of("projectId", project, "title", "t"), bearer);
                }));
            }
            for (Future<HttpResponse<String>> f : futures) {
                HttpResponse<String> r = f.get(30, TimeUnit.SECONDS);
                assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
                numbers.add(objectMapper.readTree(r.body()).get("number").asInt());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(numbers).containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, CLIENTS).boxed().toList());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4})
    void aBurstLargerThanTheConnectionPoolPreservesNumberingPerProject(int projectCount) throws Exception {
        String email = "burst-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "Burst"), null);
        String bearer = "Bearer " + send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .get("accessToken").asString();
        String org = send("POST", "/organizations",
                Map.of("name", "Burst", "slug", "burst-" + UUID.randomUUID()), bearer).get("id").asString();
        List<String> projects = new ArrayList<>();
        for (int i = 0; i < projectCount; i++) {
            projects.add(send("POST", "/projects",
                    Map.of("organizationId", org, "name", "Burst " + i, "key", "BURST" + i), bearer).get("id").asString());
        }

        CyclicBarrier start = new CyclicBarrier(BURST_CLIENTS);
        Map<String, List<Integer>> numbers = new HashMap<>();
        List<Long> latencies = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Creation>> requests = new ArrayList<>();
            for (int i = 0; i < BURST_CLIENTS; i++) {
                String project = projects.get(i % projectCount);
                requests.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    long began = System.nanoTime();
                    HttpResponse<String> response =
                            exchange("POST", "/issues", Map.of("projectId", project, "title", "Burst issue"), bearer);
                    long elapsed = System.nanoTime() - began;
                    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
                    return new Creation(project, objectMapper.readTree(response.body()).get("number").asInt(), elapsed);
                }));
            }
            for (var request : requests) {
                Creation created = request.get(30, TimeUnit.SECONDS);
                numbers.computeIfAbsent(created.project(), ignored -> new ArrayList<>()).add(created.number());
                latencies.add(created.elapsedNanos());
            }
        }

        List<Integer> expected = IntStream.rangeClosed(1, BURST_CLIENTS / projectCount).boxed().toList();
        assertThat(numbers.keySet()).containsExactlyInAnyOrderElementsOf(projects);
        assertThat(numbers.values()).allSatisfy(sequence -> assertThat(sequence).containsExactlyInAnyOrderElementsOf(expected));
        latencies.sort(Long::compareTo);
        log.info("issue creation burst: {} requests, {} projects, p50={} ms, p95={} ms",
                BURST_CLIENTS, projectCount, percentileMillis(latencies, 0.50), percentileMillis(latencies, 0.95));
    }

    private static long percentileMillis(List<Long> sorted, double percentile) {
        int index = (int) Math.ceil(percentile * sorted.size()) - 1;
        return Duration.ofNanos(sorted.get(index)).toMillis();
    }

    private JsonNode send(String method, String path, Object body, String bearer) throws Exception {
        HttpResponse<String> r = exchange(method, path, body, bearer);
        assertThat(r.statusCode()).as("%s %s -> %s", method, path, r.body()).isBetween(200, 299);
        return objectMapper.readTree(r.body());
    }

    private HttpResponse<String> exchange(String method, String path, Object body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(25))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
