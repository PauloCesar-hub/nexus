package com.nexus.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.HttpApi;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 3.4 / ADR-023: per-IP limits on the public auth routes, with the
 * production rules. Each test exhausts a DIFFERENT route: counters are per
 * route and IP, and every request here comes from 127.0.0.1.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthRateLimitIntegrationTest extends AbstractPostgresIntegrationTest {

    @DynamicPropertySource
    static void limitsOn(DynamicPropertyRegistry registry) {
        registry.add("nexus.security.rate-limit.enabled", () -> "true");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private HttpApi api;

    @BeforeEach
    void setUp() {
        api = new HttpApi(objectMapper, port);
    }

    @Test
    void loginIsLimitedPerIpAcrossAccounts() throws Exception {
        for (int i = 0; i < 30; i++) {     // credential stuffing: a different account each time
            assertThat(api.post("/auth/login", Map.of("email", "u" + i + "-" + UUID.randomUUID() + "@example.com",
                    "password", "whatever-123")).statusCode()).isEqualTo(401);
        }
        HttpResponse<String> limited = api.post("/auth/login", Map.of("email", "x@example.com", "password", "x"));
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(api.errorCode(limited)).isEqualTo("rate_limited");
        assertThat(Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 60L);
    }

    @Test
    void forgotPasswordAllowsFiveRequestsPerQuarterHour() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(api.post("/auth/password/forgot", Map.of("email", "f" + i + "@example.com")).statusCode())
                    .isEqualTo(202);
        }
        assertThat(api.post("/auth/password/forgot", Map.of("email", "f@example.com")).statusCode()).isEqualTo(429);
    }

    @Test
    void registrationAllowsTenPerHour() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(api.post("/auth/register", Map.of("email", "r-" + UUID.randomUUID() + "@example.com",
                    "password", "s3cret1234", "displayName", "R")).statusCode()).isEqualTo(201);
        }
        assertThat(api.post("/auth/register", Map.of("email", "r-" + UUID.randomUUID() + "@example.com",
                "password", "s3cret1234", "displayName", "R")).statusCode()).isEqualTo(429);
    }

    @Test
    void logoutIsNeverLimited() throws Exception {
        for (int i = 0; i < 100; i++) {
            assertThat(api.post("/auth/logout", Map.of("refreshToken", "x".repeat(43))).statusCode()).isEqualTo(204);
        }
    }
}
