package com.nexus.api.organization;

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
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ADR-013: "at least one OWNER" must hold under real concurrency. Two owners
 * demote each other at the same instant (real Tomcat threads, real Postgres).
 * Without the organization row lock both see "another owner exists" and the
 * organization ends with ZERO owners.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OwnerInvariantConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @RepeatedTest(10)
    void twoOwnersDemotingEachOtherSimultaneouslyLeaveExactlyOneOwner() throws Exception {
        String[] a = register("a");
        String[] b = register("b");
        UUID org = UUID.fromString(send("POST", "/organizations",
                Map.of("name", "C", "slug", "c-" + UUID.randomUUID().toString().substring(0, 8)), a[1]).get("id").asString());
        send("POST", "/organizations/" + org + "/members", Map.of("email", b[2], "role", "OWNER"), a[1]);

        CyclicBarrier startLine = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> aDemotesB = pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return status("PATCH", "/organizations/" + org + "/members/" + b[0], Map.of("role", "ADMIN"), a[1]);
            });
            Future<Integer> bDemotesA = pool.submit(() -> {
                startLine.await(10, TimeUnit.SECONDS);
                return status("PATCH", "/organizations/" + org + "/members/" + a[0], Map.of("role", "ADMIN"), b[1]);
            });
            List<Integer> statuses = List.of(aDemotesB.get(30, TimeUnit.SECONDS), bDemotesA.get(30, TimeUnit.SECONDS));

            int owners = jdbc.queryForObject("SELECT count(*) FROM organization_members m JOIN roles r "
                    + "ON r.id = m.role_id WHERE m.organization_id = ? AND r.name = 'OWNER'", Integer.class, org);
            assertThat(owners).as("owners left, statuses %s", statuses).isEqualTo(1);
            // the loser is either told it would remove the last owner (409), or - if it
            // ran second and had itself just been demoted - is no longer allowed (403)
            assertThat(statuses).as("statuses").contains(200).hasSize(2);
            assertThat(statuses).filteredOn(s -> s != 200).allMatch(s -> s == 409 || s == 403);
        } finally {
            pool.shutdownNow();
        }
    }

    // --- helpers: [userId, bearer, email]

    private String[] register(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        String id = send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", name),
                null).get("id").asString();
        String token = send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .get("accessToken").asString();
        return new String[] {id, "Bearer " + token, email};
    }

    private int status(String method, String path, Object body, String bearer) throws Exception {
        return exchange(method, path, body, bearer).statusCode();
    }

    private JsonNode send(String method, String path, Object body, String bearer) throws Exception {
        HttpResponse<String> response = exchange(method, path, body, bearer);
        assertThat(response.statusCode()).as("%s %s -> %s", method, path, response.body()).isBetween(200, 299);
        return objectMapper.readTree(response.body());
    }

    private HttpResponse<String> exchange(String method, String path, Object body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
