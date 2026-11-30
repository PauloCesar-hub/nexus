# Telemetry

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Observability

Request and event context introduced in **9.1**:

```mermaid
flowchart LR
    req["HTTP request"] --> span["server span"]
    req --> mdc["MDC"]
    span --> attrs["user.id · nexus.tenant_id"]
    mdc --> line["log line<br/>trace_id · span_id · u= · t="]
    ev["delivered event"] --> espan["nexus.event.delivery span<br/>event.type · transport · event.id"]
    ev --> timer["timer nexus.event.delivery<br/>event.type · transport · error"]
    espan --> attrs2["user.id · nexus.tenant_id · nexus.event_id"]
    attrs --> backend["OTLP backend — 9.2"]
    timer --> prom["Prometheus — 9.2"]
```

- **One writer for context.** `RequestContextTags` writes `user_id`,
  `tenant_id` and `event_id` to the MDC **and** to the current span
  (`user.id`, `nexus.tenant_id`, `nexus.event_id`). Logs and traces cannot
  disagree. Ids only — never an e-mail or a name.
- **One span and one timer per delivered event**, from the outbox relay and
  from broker listeners (`EventDeliveryObservation`). `event.type` and
  `transport` are low-cardinality metric tags; `event.id` is a span attribute
  only.
- **Log pattern** carries `[nexus-api,<traceId>,<spanId>] [u=<user> t=<tenant>]`
  on every line.
- **Health**: `health` is the only exposed endpoint; `show-details:
  when-authorized`; liveness/readiness groups enabled; readiness includes the
  database. Rabbit and Redis health indicators are **disabled**: both are
  buffered/best-effort, and a DOWN health would pull healthy instances
  (ADR-006/027/032).
- **Metrics**: Micrometer with percentile histograms for HTTP server requests,
  exported over OTLP with the `otel` Spring profile.
- **Tracing**: OpenTelemetry bridge, 100% sampling in the local setup. The
  `otel` profile sends traces and logs to the Collector.

#### Trace continuity (9.2)

A span that ends at the HTTP response cannot explain what happened after the
commit. The work in the tree threads one trace through the outbox and the
broker, so `HTTP → Postgres → outbox → RabbitMQ → worker` is a single trace:

```mermaid
flowchart LR
    req["request span"] -->|"TraceParents.current()"| w["OutboxWriter<br/>outbox_events.trace_parent"]
    w -->|"V27 column"| r["OutboxRelay<br/>TraceParents.resume()"]
    r --> d["delivery span<br/>child of the request"]
    r -->|"traceparent header"| b["RabbitMQ message"]
    b -->|"resume on delivery"| s["subscriber span<br/>same trace"]
    jdbc["one span per JDBC statement<br/>datasource-micrometer 2.3.1"] --> req
```

- The column is `VARCHAR(55)` and holds a standard W3C `traceparent`
  (`00-<trace>-<span>-<flags>`), so any backend reads it; it is `NULL` for events
  written outside a sampled span.
- `TraceParents` is the only place that serialises or parses it. The relay
  resumes the parent before running consumers, the broker sets it as a message
  header, and the subscription listener resumes it — the delivery span continues
  the original trace instead of starting a new one.
- A span per JDBC statement comes from `datasource-micrometer-spring-boot`
  (Boot 4 has no JDBC observation of its own), so Postgres appears inside the
  request's trace rather than next to it.

To start the local stack, set a random `NEXUS_JWT_SECRET` of at least
32 bytes, then run:

```bash
NEXUS_SPRING_PROFILES=docker,otel NEXUS_MESSAGING_ENABLED=true \
  docker compose --profile app --profile observability up -d
```

Grafana runs on `http://localhost:3001`. The Collector forwards traces to
Tempo and logs to Loki. Prometheus scrapes application and infrastructure
metrics. The dashboards cover the API, PostgreSQL, Redis and RabbitMQ.
Alertmanager can open incidents when configured with a matching token and an
operations project. See [ADR-045](../adr/ADR-045-trace-propagation-and-observability-stack.md),
[ADR-046](../adr/ADR-046-dashboards.md) and [ADR-047](../adr/ADR-047-alerts-to-incidents.md).
