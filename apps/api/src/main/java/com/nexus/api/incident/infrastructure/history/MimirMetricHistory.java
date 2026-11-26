package com.nexus.api.incident.infrastructure.history;

import com.nexus.api.incident.domain.model.MetricSeriesSummary;
import com.nexus.api.incident.domain.repository.MetricHistory;
import com.nexus.api.shared.infrastructure.http.CappedBodySubscriber;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tenant metric history in Grafana Mimir (ADR-052).
 *
 * <ul>
 *   <li><b>Tenant = organization</b>, sent as {@code X-Scope-OrgID} on EVERY call. Mimir keeps
 *       tenants apart; the id comes from the server-side scope only. Mimir trusts that header,
 *       so it must be reachable only from Nexus (network isolation, ADR-052).</li>
 *   <li>Writes: OTLP/HTTP JSON gauges labelled {@code project_id}, {@code environment_id}.</li>
 *   <li>Reads: ONE instant query built by the server - a validated metric name, the scope's
 *       project id, a window from a closed set. No caller text ever reaches PromQL.</li>
 *   <li>Bounded: connect timeout, one deadline per call, a byte cap. Failures are counted,
 *       never thrown, never logged with values (tenant data).</li>
 * </ul>
 */
final class MimirMetricHistory implements MetricHistory {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** After the OTLP translation: dots become underscores (http.error_rate -> http_error_rate). */
    private static final Pattern PROM_NAME = Pattern.compile("^[a-z][a-z0-9_]{0,63}$");
    private static final List<String> STATS = List.of("last", "min", "max", "avg", "count");
    private static final Map<String, String> FUNCTION = Map.of("last", "last_over_time", "min", "min_over_time",
            "max", "max_over_time", "avg", "avg_over_time", "count", "count_over_time");

    private final HttpClient http;
    private final URI base;
    private final Duration deadline;
    private final int maxResponseBytes;
    private final MeterRegistry meters;

    MimirMetricHistory(URI base, Duration connectTimeout, Duration deadline, int maxResponseBytes,
                       MeterRegistry meters) {
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.base = base;
        this.deadline = deadline;
        this.maxResponseBytes = maxResponseBytes;
        this.meters = meters;
    }

    @Override
    public void record(UUID organizationId, UUID projectId, UUID environmentId, String metric, BigDecimal value,
                       Instant at) {
        byte[] body = JSON.writeValueAsBytes(otlp(projectId, environmentId, metric, value, at));
        HttpRequest request = HttpRequest.newBuilder(base.resolve("/otlp/v1/metrics"))
                .header("Content-Type", "application/json")
                .header("X-Scope-OrgID", organizationId.toString())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        count("write", call(request).map(MimirMetricHistory::writeOutcome).orElse("failed"));
    }

    private static String writeOutcome(HttpResponse<byte[]> response) {
        if (response.statusCode() / 100 != 2) {
            return "http_status";
        }
        if (response.body().length == 0) {
            return "ok";
        }
        try {
            JsonNode result = JSON.readTree(response.body());
            if (!result.isObject()) {
                return "unreadable";
            }
            long rejected = result.path("partialSuccess").path("rejectedDataPoints").asLong(0);
            return rejected > 0 ? "rejected" : "ok";
        } catch (RuntimeException malformed) {
            return "unreadable";
        }
    }

    @Override
    public Optional<List<MetricSeriesSummary>> summarize(UUID organizationId, UUID projectId, String metric,
                                                         Duration window) {
        String name = metric.replace('.', '_');
        if (!PROM_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("metric name must be validated before reaching the history");
        }
        URI uri = base.resolve("/prometheus/api/v1/query?query="
                + URLEncoder.encode(query(name, projectId, window), StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri).header("X-Scope-OrgID", organizationId.toString()).GET()
                .build();
        Optional<HttpResponse<byte[]>> response = call(request);
        if (response.isEmpty() || response.get().statusCode() != 200) {
            count("read", response.isEmpty() ? "failed" : "http_status");
            return Optional.empty();
        }
        try {
            List<MetricSeriesSummary> series = parse(metric, JSON.readTree(response.get().body()));
            count("read", "ok");
            return Optional.of(series);
        } catch (RuntimeException unreadable) {
            count("read", "unreadable");
            return Optional.empty();
        }
    }

    /** e.g. {@code label_replace(last_over_time(m{project_id="..."}[1h]),"stat","last","","") or ...}. */
    static String query(String promName, UUID projectId, Duration window) {
        String selector = promName + "{project_id=\"" + projectId + "\"}[" + window.toSeconds() + "s]";
        List<String> parts = new ArrayList<>();
        for (String stat : STATS) {
            parts.add("label_replace(" + FUNCTION.get(stat) + "(" + selector + "),\"stat\",\"" + stat + "\",\"\",\"\")");
        }
        return String.join(" or ", parts);
    }

    private static List<MetricSeriesSummary> parse(String metric, JsonNode root) {
        if (!"success".equals(root.path("status").asString())) {
            throw new IllegalStateException("query failed");
        }
        Map<String, Map<String, Double>> byEnvironment = new LinkedHashMap<>();
        for (JsonNode sample : root.path("data").path("result")) {
            String environment = sample.path("metric").path("environment_id").asString("");
            String stat = sample.path("metric").path("stat").asString();
            double value = Double.parseDouble(sample.path("value").get(1).asString());
            byEnvironment.computeIfAbsent(environment, e -> new LinkedHashMap<>()).put(stat, value);
        }
        List<MetricSeriesSummary> series = new ArrayList<>();
        byEnvironment.forEach((environment, stats) -> series.add(new MetricSeriesSummary(metric,
                environment.isEmpty() ? null : UUID.fromString(environment), stats.get("last"), stats.get("min"),
                stats.get("max"), stats.get("avg"), stats.getOrDefault("count", 0d).longValue())));
        return series;
    }

    private static Map<String, Object> otlp(UUID projectId, UUID environmentId, String metric, BigDecimal value,
                                            Instant at) {
        List<Map<String, Object>> attributes = new ArrayList<>();
        attributes.add(attribute("project_id", projectId.toString()));
        if (environmentId != null) {
            attributes.add(attribute("environment_id", environmentId.toString()));
        }
        long nanos = TimeUnit.SECONDS.toNanos(at.getEpochSecond()) + at.getNano();
        Map<String, Object> point = Map.of("timeUnixNano", Long.toString(nanos), "asDouble", value.doubleValue(),
                "attributes", attributes);
        Map<String, Object> gauge = Map.of("name", metric, "gauge", Map.of("dataPoints", List.of(point)));
        return Map.of("resourceMetrics", List.of(Map.of("resource", Map.of(),
                "scopeMetrics", List.of(Map.of("scope", Map.of("name", "nexus"), "metrics", List.of(gauge))))));
    }

    private static Map<String, Object> attribute(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }

    private Optional<HttpResponse<byte[]>> call(HttpRequest request) {
        CompletableFuture<HttpResponse<byte[]>> exchange =
                http.sendAsync(request, info -> new CappedBodySubscriber(maxResponseBytes));
        try {
            return Optional.of(exchange.get(deadline.toMillis(), TimeUnit.MILLISECONDS));
        } catch (InterruptedException interrupted) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception failed) {       // timeout, connection, too large: all "unavailable"
            exchange.cancel(true);
            return Optional.empty();
        }
    }

    private void count(String operation, String outcome) {
        meters.counter("nexus.metrics.history", "operation", operation, "outcome", outcome).increment();
    }
}
