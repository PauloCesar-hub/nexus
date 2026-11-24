package com.nexus.api.issue.interfaces.rest;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * ROADMAP 1.10 / ADR-002 under real concurrency: N clients that all read the
 * issue at the same version change its status at the same instant
 * (CyclicBarrier, real Tomcat threads, real Postgres). Exactly one must win;
 * every other gets 409 with the winner's version - no lost update, no 500.
 *
 * <p>Mutation-tested: removing {@code AND i.version = :expectedVersion} from
 * the UPDATE makes this fail (all callers "win", last writer silently
 * overwrites) - see ADR-002 follow-up note.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IssueStatusConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final int WRITERS = 10;
    /** Every target is a LEGAL move from BACKLOG (ADR-015), so the only possible 409 is the version race. */
    private static final List<String> STATUSES = List.of("TODO", "IN_PROGRESS", "CANCELLED");

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();
    private String bearer;
    private UUID issueId;

    @BeforeEach
    void createIssue() throws Exception {
        String email = "conc-" + UUID.randomUUID() + "@example.com";
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "C"));
        bearer = "Bearer " + send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"))
                .body().get("accessToken").asString();
        String orgId = send("POST", "/organizations",
                Map.of("name", "Conc", "slug", "conc-" + UUID.randomUUID().toString().substring(0, 8)))
                .body().get("id").asString();
        String projectId = send("POST", "/projects",
                Map.of("organizationId", orgId, "name", "P", "key", "CONC")).body().get("id").asString();
        issueId = UUID.fromString(send("POST", "/issues",
                Map.of("projectId", projectId, "title", "Race me")).body().get("id").asString());
    }

    @RepeatedTest(5)
    void exactlyOneOfManySimultaneousWritersWins() throws Exception {
        long version = currentVersion();

        List<Result> results = race(version);

        List<Result> winners = results.stream().filter(r -> r.status == 200).toList();
        List<Result> losers = results.stream().filter(r -> r.status == 409).toList();
        assertThat(results).as("all results %s", results).allMatch(r -> r.status == 200 || r.status == 409);
        assertThat(winners).as("winners %s", results).hasSize(1);
        assertThat(losers).hasSize(WRITERS - 1);

        // Losers are told the version that actually won, so they can re-read and retry.
        assertThat(losers).allMatch(r -> r.body.get("currentVersion").asLong() == version + 1);
        assertThat(winners.get(0).body.get("version").asLong()).isEqualTo(version + 1);

        // And the stored row is the winner's write - nobody silently overwrote it.
        JsonNode stored = send("GET", "/issues/" + issueId, null).body();
        assertThat(stored.get("version").asLong()).isEqualTo(version + 1);
        assertThat(stored.get("status").asString()).isEqualTo(winners.get(0).body.get("status").asString());
    }

    /** ADR-015: detail edits and status changes compete for the SAME version - one winner across both. */
    @RepeatedTest(5)
    void detailEditsAndStatusChangesShareTheVersionSoStillExactlyOneWins() throws Exception {
        long version = currentVersion();
        CyclicBarrier startLine = new CyclicBarrier(WRITERS);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        try {
            List<Future<Result>> futures = new ArrayList<>();
            for (int i = 0; i < WRITERS; i++) {
                boolean editDetails = i % 2 == 0;
                int n = i;
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    Response r = editDetails
                            ? send("PATCH", "/issues/" + issueId, Map.of("title", "T" + n, "expectedVersion", version))
                            : send("PATCH", "/issues/" + issueId + "/status",
                                    Map.of("status", STATUSES.get(n % STATUSES.size()), "expectedVersion", version));
                    return new Result(r.status(), r.body());
                }));
            }
            List<Result> results = new ArrayList<>();
            for (Future<Result> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            assertThat(results).as("%s", results).filteredOn(r -> r.status == 200).hasSize(1);
            assertThat(results).filteredOn(r -> r.status == 409).hasSize(WRITERS - 1)
                    .allMatch(r -> r.body.get("currentVersion").asLong() == version + 1);
            assertThat(currentVersion()).isEqualTo(version + 1);
        } finally {
            pool.shutdownNow();
        }
    }

    private List<Result> race(long expectedVersion) throws Exception {
        CyclicBarrier startLine = new CyclicBarrier(WRITERS);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        try {
            List<Future<Result>> futures = new ArrayList<>();
            for (int i = 0; i < WRITERS; i++) {
                String target = STATUSES.get(i % STATUSES.size());
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    Response r = send("PATCH", "/issues/" + issueId + "/status",
                            Map.of("status", target, "expectedVersion", expectedVersion));
                    return new Result(r.status(), r.body());
                }));
            }
            List<Result> results = new ArrayList<>();
            for (Future<Result> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private long currentVersion() throws Exception {
        return send("GET", "/issues/" + issueId, null).body().get("version").asLong();
    }

    private Response send(String method, String path, Object body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json");
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        request.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode json = response.body().isBlank() ? objectMapper.nullNode() : objectMapper.readTree(response.body());
        return new Response(response.statusCode(), json);
    }

    private record Response(int status, JsonNode body) {
    }

    private record Result(int status, JsonNode body) {
        @Override
        public String toString() {
            return status + (body.has("status") ? ":" + body.get("status").asString() : "");
        }
    }
}
