package com.nexus.api.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * ROADMAP 1.3, end-to-end half: N clients hit the real server at the same
 * instant (CyclicBarrier) with the same email / slug. Exactly one wins with
 * 201; every other caller gets the 409 the pre-check would give - never 500.
 *
 * <p>Timing-dependent by nature: before the fix this was LIKELY to fail, not
 * certain. After the fix it must always pass (the outcome no longer depends
 * on timing). The deterministic proof is
 * {@link UniqueConstraintTranslationIntegrationTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DuplicateRaceIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final int CONCURRENT_CALLERS = 10;

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @RepeatedTest(3)
    void concurrentRegistrationsWithTheSameEmail() throws Exception {
        String body = json(Map.of(
                "email", "race-" + UUID.randomUUID() + "@example.com",
                "password", "s3cret1234",
                "displayName", "Racer"));

        List<Integer> statuses = race(() -> post("/auth/register", body, null));

        assertExactlyOneWinner(statuses);
    }

    @RepeatedTest(3)
    void concurrentOrganizationsWithTheSameSlug() throws Exception {
        String bearer = registerAndLogin();
        String body = json(Map.of("name", "Racing Org", "slug", "race-" + UUID.randomUUID().toString().substring(0, 8)));

        List<Integer> statuses = race(() -> post("/organizations", body, bearer));

        assertExactlyOneWinner(statuses);
    }

    private static void assertExactlyOneWinner(List<Integer> statuses) {
        assertThat(statuses).as("statuses %s", statuses).doesNotContain(500);
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(CONCURRENT_CALLERS - 1);
    }

    private List<Integer> race(java.util.concurrent.Callable<Integer> call) throws Exception {
        CyclicBarrier startLine = new CyclicBarrier(CONCURRENT_CALLERS);
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_CALLERS);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < CONCURRENT_CALLERS; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private int post(String path, String body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private String registerAndLogin() throws Exception {
        String email = "racer-" + UUID.randomUUID() + "@example.com";
        assertThat(post("/auth/register",
                json(Map.of("email", email, "password", "s3cret1234", "displayName", "R")), null)).isEqualTo(201);
        HttpResponse<String> login = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json(Map.of("email", email, "password", "s3cret1234"))))
                .build(), HttpResponse.BodyHandlers.ofString());
        return "Bearer " + objectMapper.readTree(login.body()).get("accessToken").asText();
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }
}
