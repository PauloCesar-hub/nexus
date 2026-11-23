package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.Socket;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * ADR-005 bypass attempts against the REAL embedded Tomcat. MockMvc skips
 * Tomcat's own URI parsing/normalisation, which is exactly where
 * allowlist-vs-router mismatches come from, so these must go over a socket.
 *
 * <p>Raw socket instead of an HTTP client on purpose: clients normalise or
 * reject odd paths before sending, which would make the test lie.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PathBypassRealServerIntegrationTest extends AbstractPostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @ParameterizedTest
    @ValueSource(strings = {
            "/auth/login/../../me",
            "/auth/register/..;/..;/me",
            "/auth/login;/../../me",
            "/me;jsessionid=abc",
            "//me",
            "/%2e%2e/me",
            "/auth/login/%2E%2E/%2e%2e/me",
            "/auth/login%2f..%2f..%2fme",
            "/actuator/health/..;/env",
            "/actuator/health/%2e%2e/prometheus"
    })
    void nonCanonicalPathsNeverReachAProtectedResourceAnonymously(String rawPath) throws Exception {
        String response = rawGet(rawPath);

        assertThat(statusOf(response)).as("status for %s", rawPath).isEqualTo(400);
        assertThat(response).doesNotContain("userId");
    }

    @Test
    void controlPublicHealthIsReachableOverTheRealServer() throws Exception {
        String response = rawGet("/actuator/health");
        // 200 or 503 (Redis down, ROADMAP 1.13) - either way the health endpoint
        // answered without a token, which is what this control proves.
        assertThat(statusOf(response)).isIn(200, 503);
        assertThat(response).contains("\"status\":");
    }

    @Test
    void controlProtectedPathIs401OverTheRealServer() throws Exception {
        assertThat(statusOf(rawGet("/me"))).isEqualTo(401);
    }

    private String rawGet(String rawPath) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write(("GET " + rawPath + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static int statusOf(String rawResponse) {
        // "HTTP/1.1 401 " -> 401
        return Integer.parseInt(rawResponse.substring(9, 12));
    }
}
