package com.nexus.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.HttpApi;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 3.4 / ADR-023: per-account login throttle with the production values (5 per 15 min). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginThrottleIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "s3cret1234";

    @DynamicPropertySource
    static void productionThrottle(DynamicPropertyRegistry registry) {
        registry.add("nexus.security.login-throttle.max-attempts", () -> "5");
        registry.add("nexus.security.login-throttle.window", () -> "15m");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpApi api;

    @BeforeEach
    void setUp() {
        api = new HttpApi(objectMapper, port);
    }

    @Test
    void afterFiveAttemptsEvenTheRightPasswordIsRefused() throws Exception {
        String email = register();
        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong-password").statusCode()).isEqualTo(401);
        }
        HttpResponse<String> locked = login(email, PASSWORD);
        assertThat(locked.statusCode()).isEqualTo(429);
        assertThat(api.errorCode(locked)).isEqualTo("too_many_attempts");
        assertThat(Long.parseLong(locked.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 900L);
    }

    @Test
    void unknownAddressesAreThrottledIdenticallySo429sRevealNothing() throws Exception {
        String known = register();
        String unknown = "ghost-" + UUID.randomUUID() + "@example.com";
        for (int i = 0; i < 5; i++) {
            assertThat(login(known, "wrong-password").statusCode()).isEqualTo(401);
            assertThat(login(unknown, "wrong-password").statusCode()).isEqualTo(401);
        }
        HttpResponse<String> knownLocked = login(known, "wrong-password");
        HttpResponse<String> unknownLocked = login(unknown, "wrong-password");
        assertThat(unknownLocked.statusCode()).isEqualTo(429);
        assertThat(api.withoutTimestamp(unknownLocked)).isEqualTo(api.withoutTimestamp(knownLocked));
    }

    @Test
    void aSuccessfulLoginStartsTheCountAgain() throws Exception {
        String email = register();
        for (int i = 0; i < 4; i++) {
            login(email, "wrong-password");
        }
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong-password").statusCode()).as("attempt %d", i + 1).isEqualTo(401);
        }
    }

    @Test
    void theKeyIgnoresCaseAndSurroundingSpaces() throws Exception {
        String email = register();
        for (int i = 0; i < 5; i++) {
            login(i % 2 == 0 ? email.toUpperCase(java.util.Locale.ROOT) : "  " + email + " ", "wrong-password");
        }
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(429);
    }

    @Test
    void theLockEndsWithTheWindow() throws Exception {
        String email = register();
        for (int i = 0; i < 6; i++) {
            login(email, "wrong-password");
        }
        jdbc.update("UPDATE login_throttles SET window_started_at = now() - interval '16 minutes' WHERE email_key = ?",
                email);
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void resettingThePasswordUnlocksTheAccount() throws Exception {
        String email = register();
        for (int i = 0; i < 6; i++) {
            login(email, "wrong-password");
        }
        api.post("/auth/password/forgot", Map.of("email", email));
        String token = mailpit().await(email, "Reset your password").token();
        assertThat(api.post("/auth/password/reset", Map.of("token", token, "newPassword", "brand-new-pass"))
                .statusCode()).isEqualTo(204);
        assertThat(login(email, "brand-new-pass").statusCode()).isEqualTo(200);
    }

    @Test
    void aParallelBurstGetsAtMostFivePasswordChecks() throws Exception {
        String email = register();
        int clients = 20;
        CyclicBarrier startLine = new CyclicBarrier(clients);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                futures.add(pool.submit(() -> {
                    startLine.await(10, TimeUnit.SECONDS);
                    return login(email, "wrong-password");
                }));
            }
            for (Future<HttpResponse<String>> f : futures) {
                statuses.add(f.get(60, TimeUnit.SECONDS).statusCode());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses.stream().filter(s -> s == 401)).hasSize(5);
        assertThat(statuses.stream().filter(s -> s == 429)).hasSize(clients - 5);
    }

    private String register() throws Exception {
        String email = "thr-" + UUID.randomUUID() + "@example.com";
        assertThat(api.post("/auth/register", Map.of("email", email, "password", PASSWORD, "displayName", "T"))
                .statusCode()).isEqualTo(201);
        return email;
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        return api.post("/auth/login", Map.of("email", email, "password", password));
    }
}
