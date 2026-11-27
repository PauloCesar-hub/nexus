package com.nexus.api.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.HttpApi;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 4.5 / ADR-024: labels, comment edits/deletes and account-security events reach the trail. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuditCoverageIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "s3cret1234";

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private HttpApi api;

    @BeforeEach
    void setUp() {
        api = new HttpApi(objectMapper, port);
    }

    @Test
    void labelsAndCommentEditsAreAuditedOncePerRealChangeWithoutTheirText() throws Exception {
        String email = register();
        String bearer = "Bearer " + login(email).get("accessToken").asString();
        String org = id(send("POST", "/organizations", Map.of("name", "L", "slug", "l-" + suffix()), bearer));
        String project = id(send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "LAB"), bearer));
        String issue = id(send("POST", "/issues", Map.of("projectId", project, "title", "t"), bearer));
        String label = id(send("POST", "/projects/" + project + "/labels",
                Map.of("name", "SECRET-LABEL", "color", "#aa0000"), bearer));
        ok(send("PATCH", "/projects/" + project + "/labels/" + label, Map.of("name", "SECRET-LABEL-2"), bearer));
        for (int i = 0; i < 2; i++) {      // idempotent writes: the second one changes nothing
            ok(send("POST", "/issues/" + issue + "/labels/" + label, null, bearer));
        }
        for (int i = 0; i < 2; i++) {
            ok(send("DELETE", "/issues/" + issue + "/labels/" + label, null, bearer));
        }
        ok(send("DELETE", "/projects/" + project + "/labels/" + label, null, bearer));
        String comment = id(send("POST", "/issues/" + issue + "/comments", Map.of("body", "hi"), bearer));
        ok(send("PATCH", "/issues/" + issue + "/comments/" + comment,
                Map.of("body", "SECRET-EDIT", "expectedVersion", 0), bearer));
        ok(send("DELETE", "/issues/" + issue + "/comments/" + comment, null, bearer));

        assertThat(types(org)).containsSubsequence("COMMENT_DELETED", "COMMENT_EDITED", "COMMENT_ADDED",
                "LABEL_DELETED", "ISSUE_LABEL_REMOVED", "ISSUE_LABEL_ADDED", "LABEL_UPDATED", "LABEL_CREATED");
        assertThat(count(org, "ISSUE_LABEL_ADDED")).isEqualTo(1);
        assertThat(count(org, "ISSUE_LABEL_REMOVED")).isEqualTo(1);
        assertThat(String.join("", jdbc.queryForList("SELECT metadata::text FROM audit_events WHERE tenant_id = ?::uuid",
                String.class, org))).doesNotContain("SECRET");
    }

    @Test
    void accountSecurityEventsArePlatformLevelWithTheAccountAsActor() throws Exception {
        String email = register();
        UUID user = userId(email);
        JsonNode first = login(email);
        String bearer = "Bearer " + first.get("accessToken").asString();
        String verification = mailpit().await(email, "Confirm your e-mail").token();
        ok(api.post("/auth/verify-email", Map.of("token", verification)));

        JsonNode rotated = json(api.post("/auth/refresh", Map.of("refreshToken", first.get("refreshToken").asString())));
        // Past the reuse grace (ADR-020 amendment): a replay right after the rotation is not reuse.
        jdbc.update("UPDATE refresh_tokens SET rotated_at = rotated_at - interval '11 seconds' "
                + "WHERE user_id = ? AND rotated_at IS NOT NULL", user);
        assertThat(api.post("/auth/refresh", Map.of("refreshToken", first.get("refreshToken").asString())).statusCode())
                .isEqualTo(401);                                      // reuse of the rotated token
        JsonNode second = login(email);
        for (int i = 0; i < 2; i++) {      // a repeated logout ends nothing new
            ok(api.post("/auth/logout", Map.of("refreshToken", second.get("refreshToken").asString())));
        }
        ok(send("POST", "/me/password", Map.of("currentPassword", PASSWORD, "newPassword", "brand-new-pass"), bearer));
        ok(api.post("/auth/password/forgot", Map.of("email", email)));
        String reset = mailpit().await(email, "Reset your password").token();
        ok(api.post("/auth/password/reset", Map.of("token", reset, "newPassword", "another-pass-1")));
        String fresh = "Bearer " + json(api.post("/auth/login", Map.of("email", email, "password", "another-pass-1")))
                .get("accessToken").asString();
        ok(send("POST", "/me/deactivate", Map.of("currentPassword", "another-pass-1"), fresh));

        List<String> trail = jdbc.queryForList("SELECT type FROM audit_events WHERE resource_id = ? AND tenant_id IS NULL "
                + "AND actor_id = ? ORDER BY occurred_at, id", String.class, user, user);
        assertThat(trail).containsSubsequence("USER_REGISTERED", "LOGGED_IN", "EMAIL_VERIFIED",
                "REFRESH_TOKEN_REUSE_DETECTED", "LOGGED_IN", "LOGGED_OUT", "PASSWORD_CHANGED", "PASSWORD_RESET",
                "LOGGED_IN", "ACCOUNT_DEACTIVATED");
        assertThat(trail.stream().filter("LOGGED_OUT"::equals)).hasSize(1);
        assertThat(rotated.get("accessToken")).isNotNull();
    }

    @Test
    void aFailedLoginLeavesNoRecord() throws Exception {
        String email = register();
        UUID user = userId(email);
        assertThat(api.post("/auth/login", Map.of("email", email, "password", "wrong-password")).statusCode())
                .isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE resource_id = ? AND type = 'LOGGED_IN'",
                Integer.class, user)).isZero();
    }

    // --- helpers

    private List<String> types(String org) {
        return jdbc.queryForList("SELECT type FROM audit_events WHERE tenant_id = ?::uuid ORDER BY occurred_at DESC, id",
                String.class, org);
    }

    private int count(String org, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE tenant_id = ?::uuid AND type = ?",
                Integer.class, org, type);
    }

    private UUID userId(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private String register() throws Exception {
        String email = "cov-" + UUID.randomUUID() + "@example.com";
        ok(api.post("/auth/register", Map.of("email", email, "password", PASSWORD, "displayName", "C")));
        return email;
    }

    private JsonNode login(String email) throws Exception {
        return json(api.post("/auth/login", Map.of("email", email, "password", PASSWORD)));
    }

    private HttpResponse<String> send(String method, String path, Object body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").header("Authorization", bearer)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void ok(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 299);
    }

    private JsonNode json(HttpResponse<String> r) {
        ok(r);
        return objectMapper.readTree(r.body());
    }

    private String id(HttpResponse<String> r) {
        return json(r).get("id").asString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
