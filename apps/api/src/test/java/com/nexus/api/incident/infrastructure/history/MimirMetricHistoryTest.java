package com.nexus.api.incident.infrastructure.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.incident.domain.model.MetricSeriesSummary;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The Mimir adapter against a stub (ADR-052): tenant header, wire format, a server-built query, bounds. */
class MimirMetricHistoryTest {

    private final UUID org = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final UUID environment = UUID.randomUUID();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AtomicReference<String> tenant = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private MimirMetricHistory stub(int status, String reply, long delayMillis) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            tenant.set(exchange.getRequestHeaders().getFirst("X-Scope-OrgID"));
            path.set(exchange.getRequestURI().getRawPath() + "?" + exchange.getRequestURI().getRawQuery());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return new MimirMetricHistory(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                Duration.ofSeconds(1), Duration.ofMillis(800), 65_536, meters);
    }

    @Test
    void recordsAnOtlpGaugeUnderTheOrganizationsTenant() throws IOException {
        stub(200, "", 0).record(org, project, environment, "http.error_rate", new BigDecimal("7.25"),
                Instant.ofEpochSecond(1_700_000_000, 5));

        assertThat(tenant.get()).isEqualTo(org.toString());
        assertThat(path.get()).startsWith("/otlp/v1/metrics");
        JsonNode metric = JsonMapper.builder().build().readTree(body.get()).path("resourceMetrics").get(0)
                .path("scopeMetrics").get(0).path("metrics").get(0);
        assertThat(metric.path("name").asString()).isEqualTo("http.error_rate");
        JsonNode point = metric.path("gauge").path("dataPoints").get(0);
        assertThat(point.path("asDouble").asDouble()).isEqualTo(7.25);
        assertThat(point.path("timeUnixNano").asString()).isEqualTo("1700000000000000005");
        assertThat(point.path("attributes").toString()).contains(project.toString()).contains(environment.toString());
        assertThat(meters.get("nexus.metrics.history").tag("outcome", "ok").counter().count()).isEqualTo(1);
    }

    @Test
    void anOtlpPartialRejectionIsNotCountedAsASuccessfulWrite() throws IOException {
        stub(200, """
                {"partialSuccess":{"rejectedDataPoints":"1","errorMessage":"sample rejected"}}
                """, 0).record(org, project, environment, "http.error_rate", BigDecimal.ONE, Instant.now());

        assertThat(meters.get("nexus.metrics.history").tags("operation", "write", "outcome", "rejected")
                .counter().count()).isEqualTo(1);
        assertThat(meters.find("nexus.metrics.history").tag("outcome", "ok").counter()).isNull();
    }

    @Test
    void theQueryIsBuiltByTheServerFromTheScope() throws IOException {
        stub(200, "{\"status\":\"success\",\"data\":{\"result\":[]}}", 0)
                .summarize(org, project, "http.error_rate", Duration.ofHours(1));

        assertThat(tenant.get()).isEqualTo(org.toString());
        String query = URLDecoder.decode(path.get().substring(path.get().indexOf("query=") + 6), StandardCharsets.UTF_8);
        assertThat(query).isEqualTo(MimirMetricHistory.query("http_error_rate", project, Duration.ofHours(1)));
        assertThat(query).contains("http_error_rate{project_id=\"" + project + "\"}[3600s]")
                .contains("last_over_time").contains("min_over_time").contains("max_over_time")
                .contains("avg_over_time").contains("count_over_time");
    }

    @Test
    void anUnvalidatedNameNeverReachesPromQl() throws IOException {
        MimirMetricHistory history = stub(200, "{}", 0);
        for (String bad : List.of("x\"} or up{", "a b", "Up", "1abc", "a{b}", "x".repeat(65))) {
            assertThatThrownBy(() -> history.summarize(org, project, bad, Duration.ofHours(1)))
                    .as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(path.get()).isNull();
    }

    @Test
    void parsesOneSummaryPerEnvironment() throws IOException {
        String e = environment.toString();
        MimirMetricHistory history = stub(200, """
                {"status":"success","data":{"resultType":"vector","result":[
                 {"metric":{"environment_id":"%s","stat":"last"},"value":[1,"7.2"]},
                 {"metric":{"environment_id":"%s","stat":"min"},"value":[1,"1"]},
                 {"metric":{"environment_id":"%s","stat":"max"},"value":[1,"9.5"]},
                 {"metric":{"environment_id":"%s","stat":"avg"},"value":[1,"4"]},
                 {"metric":{"environment_id":"%s","stat":"count"},"value":[1,"12"]},
                 {"metric":{"stat":"last"},"value":[1,"3"]},
                 {"metric":{"stat":"count"},"value":[1,"1"]}]}}""".formatted(e, e, e, e, e), 0);

        List<MetricSeriesSummary> series = history.summarize(org, project, "error_rate", Duration.ofMinutes(15))
                .orElseThrow();

        assertThat(series).containsExactly(
                new MetricSeriesSummary("error_rate", environment, 7.2, 1.0, 9.5, 4.0, 12),
                new MetricSeriesSummary("error_rate", null, 3.0, null, null, null, 1));
    }

    @Test
    void failuresAreUnavailableNeverThrown() throws IOException {
        assertThat(stub(500, "boom", 0).summarize(org, project, "m", Duration.ofHours(1))).isEmpty();
        stop();
        assertThat(stub(200, "not json", 0).summarize(org, project, "m", Duration.ofHours(1))).isEmpty();
        stop();
        assertThat(stub(200, "{\"status\":\"error\"}", 0).summarize(org, project, "m", Duration.ofHours(1))).isEmpty();
        stop();
        long started = System.nanoTime();
        assertThat(stub(200, "{}", 3_000).summarize(org, project, "m", Duration.ofHours(1))).isEmpty();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        stop();
        MimirMetricHistory slowWrite = stub(200, "", 3_000);
        slowWrite.record(org, project, null, "m", BigDecimal.ONE, Instant.now());   // returns, does not throw
        assertThat(meters.get("nexus.metrics.history").tag("outcome", "failed").counters()).isNotEmpty();
    }

    @Test
    void aDeadStoreIsUnavailable() {
        MimirMetricHistory dead = new MimirMetricHistory(URI.create("http://127.0.0.1:1"), Duration.ofMillis(300),
                Duration.ofMillis(500), 1024, meters);

        assertThat(dead.summarize(org, project, "m", Duration.ofHours(1))).isEqualTo(Optional.empty());
        dead.record(org, project, null, "m", BigDecimal.ONE, Instant.now());
    }
}
