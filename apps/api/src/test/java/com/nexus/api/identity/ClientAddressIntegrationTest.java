package com.nexus.api.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * ADR-056: who "the client" is for the per-IP auth limits (ADR-037), through the REAL Tomcat
 * (MockMvc skips its valves). Every request here comes from 127.0.0.1; {@code forgot} allows 5
 * requests per IP per quarter hour, so the 6th says whether two requests shared a budget.
 */
class ClientAddressIntegrationTest {

    static HttpResponse<String> forgot(int port, String forwardedFor) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/auth/password/forgot"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"nobody@example.com\"}"));
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor);
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    static void exhaust(int port, String forwardedFor) throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(forgot(port, forwardedFor).statusCode()).isEqualTo(202);
        }
    }

    /** The default: the header is ignored, whatever it says. Forging it never buys a fresh budget. */
    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    class ByDefault extends AbstractPostgresIntegrationTest {

        @DynamicPropertySource
        static void limitsOn(DynamicPropertyRegistry registry) {
            registry.add("nexus.security.rate-limit.enabled", () -> "true");
        }

        @LocalServerPort
        private int port;

        @Test
        void aForgedForwardedForIsIgnored() throws Exception {
            for (int i = 0; i < 5; i++) {
                assertThat(forgot(port, "198.51.100." + i).statusCode()).isEqualTo(202);
            }
            assertThat(forgot(port, "203.0.113.77").statusCode()).as("same peer, same budget").isEqualTo(429);
        }
    }

    /** Forward headers ON, but the peer is not in the list: still ignored. */
    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    class FromAnUntrustedPeer extends AbstractPostgresIntegrationTest {

        @DynamicPropertySource
        static void limitsOn(DynamicPropertyRegistry registry) {
            registry.add("nexus.security.rate-limit.enabled", () -> "true");
            registry.add("server.forward-headers-strategy", () -> "native");
            registry.add("server.tomcat.remoteip.internal-proxies", () -> "10\\.9\\.9\\.9");
        }

        @LocalServerPort
        private int port;

        @Test
        void theHeaderOfAPeerNotInTheListIsIgnored() throws Exception {
            for (int i = 0; i < 5; i++) {
                assertThat(forgot(port, "198.51.100." + i).statusCode()).isEqualTo(202);
            }
            assertThat(forgot(port, "203.0.113.77").statusCode()).isEqualTo(429);
        }
    }

    /** The BFF's address is trusted: each real client gets its own budget, and forging the left part does not help. */
    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    class BehindATrustedProxy extends AbstractPostgresIntegrationTest {

        @DynamicPropertySource
        static void limitsOn(DynamicPropertyRegistry registry) {
            registry.add("nexus.security.rate-limit.enabled", () -> "true");
            registry.add("server.forward-headers-strategy", () -> "native");
            registry.add("server.tomcat.remoteip.internal-proxies", () -> "127\\.0\\.0\\.1");
        }

        @LocalServerPort
        private int port;

        @Test
        void eachForwardedClientHasItsOwnBudget() throws Exception {
            exhaust(port, "198.51.100.10");
            assertThat(forgot(port, "198.51.100.10").statusCode()).isEqualTo(429);
            assertThat(forgot(port, "198.51.100.11").statusCode()).as("another client").isEqualTo(202);
        }

        @Test
        void theRightmostUntrustedAddressCountsNotWhatTheClientWroteBeforeIt() throws Exception {
            // The client sends its own header; the proxy appends the address it saw (198.51.100.20).
            for (int i = 0; i < 5; i++) {
                assertThat(forgot(port, "203.0.113." + i + ", 198.51.100.20").statusCode()).isEqualTo(202);
            }
            assertThat(forgot(port, "192.0.2.99, 198.51.100.20").statusCode()).as("forged left part").isEqualTo(429);
        }

        @Test
        void withoutTheHeaderThePeerItselfIsTheClient() throws Exception {
            exhaust(port, null);
            assertThat(forgot(port, null).statusCode()).isEqualTo(429);
        }
    }
}
