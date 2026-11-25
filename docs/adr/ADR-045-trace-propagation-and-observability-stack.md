# ADR-045 - One trace from HTTP to the worker; the local observability stack

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 9.2 asks for two things:
- an OpenTelemetry Collector, Prometheus, Grafana, Loki and Tempo in compose;
- one trace across HTTP → Postgres → RabbitMQ → worker → Redis.

After 9.1 (ADR-044), each event delivery had its own span, but it **started a
new trace**: the asynchronous hops (outbox row, AMQP message) carried no
context. Postgres had no spans at all. The app exported nothing, because the
OTLP endpoints were deliberately unset since ROADMAP 0.6.

## Decision

### Trace propagation through the event pipeline (W3C `traceparent`)
- **Outbox:** `OutboxWriter` stores the current span as a W3C traceparent in
  `outbox_events.trace_parent` (V27), in the business transaction.
- **Relay:** `OutboxRelay` resumes that context around the
  `nexus.event.delivery` observation, so the delivery span is a **child of the
  span that wrote the event**.
- **Broker:** `RabbitEventBroker` puts the delivery span's traceparent in the
  AMQP `traceparent` header. `SubscriptionListener` resumes it, so the
  subscriber's span is a child of the publishing delivery.
- The standard format, through `TraceParents`, a small wrapper around the
  OpenTelemetry W3C propagator. Any tool reads it.
- **A missing or malformed traceparent means a fresh trace, never an error.**
  Tracing must not break delivery. Old rows and work outside a span have
  none.
- **Parent, not link:** an event is part of the request that caused it.
  Retries keep the same parent.

### Spans for the stores
- **Postgres:** `datasource-micrometer-spring-boot` (2.3.1, built for Boot 4.1)
  produces `connection`, `query` and `result-set` CLIENT spans.
  - The SQL text is recorded with `?` placeholders, **never the bound
    values**. A test checks that no user e-mail or token appears in query
    spans.
- **Redis:** Boot 4's `LettuceObservationAutoConfiguration`, with no code. For
  example, the rate limiter's `evalsha`.

### Export: opt-in `otel` Spring profile
- `application-otel.yml` points traces, metrics (15 s step) and logs at the
  collector (`NEXUS_OTEL_COLLECTOR`, default `otel-collector`). Without the
  profile nothing exports, so there are no "Failed to export" logs (ROADMAP
  0.6).
- **Logs** go through `logback-spring.xml`, which keeps Boot's console output
  unchanged and adds the OpenTelemetry Logback appender.
  - The appender is `opentelemetry-logback-appender-1.0` 2.34.0-alpha, the
    instrumentation release built on OpenTelemetry 1.68.0, the SDK Boot 4.2
    ships. Bump them together.
  - Records carry `trace_id`, `span_id`, `user_id`, `tenant_id` and
    `event_id` as structured metadata in Loki.
- **With `otel`, the dev JWT secret is refused** (`JwtSecretGuard`: only pure
  dev/test may use it). That is kept as is; set `NEXUS_JWT_SECRET`.
- Metrics are **pushed** over OTLP to the collector, and Prometheus scrapes the
  collector. `/actuator/prometheus` stays unexposed (CLAUDE.md: only health on
  the public port).
  - The OTLP path names timers with a `_milliseconds` suffix
    (`http_server_requests_milliseconds_bucket`,
    `nexus_event_delivery_milliseconds_count`). The 9.3 dashboards must use
    those names.

### The stack: compose profile `observability`, local development only

| Service | Image | Role |
|---|---|---|
| Collector | `otel/opentelemetry-collector-contrib:0.166.0` | OTLP in (4317/4318), out to Tempo (`otlp_grpc`), Prometheus exporter (:8889), Loki (`otlp_http`, `/otlp`) |
| Tempo | `grafana/tempo:2.6.1` | local storage |
| Loki | `grafana/loki:3.3.2` | default local config, native OTLP |
| Prometheus | `prom/prometheus:v3.1.0` | scrapes the collector |
| Grafana | `grafana/grafana:11.4.0` | provisioned datasources, trace-to-logs; anonymous admin; port **3001**, because 3000 is the web app |

- Every port is bound to `127.0.0.1` (ADR-043).
- **Collector 0.116.0 was tried first:** its arm64 image did not start on this
  machine (`exec /otelcol-contrib: no such file or directory`). 0.166.0
  removed `resource_to_telemetry_conversion` and renamed the
  `otlp`/`otlphttp` exporters; the config uses the current names.

## Verification
- **Tests:**
  - `RequestContextObservabilityIntegrationTest`: the outbox row's traceparent
    is the request's; the delivery span has the same trace id and its parent
    is the span that wrote the event; Postgres `query` spans are in the
    request's trace, without user data.
  - `BrokerTracePropagationIntegrationTest`, against a real RabbitMQ: request,
    outbox delivery and broker subscriber in one trace; the subscriber is a
    child of the publishing delivery, with user, tenant, event and type. This
    also closes ADR-044's untested broker path.
  - Mutation testing, 4/4 killed: traceparent not stored; outbox does not
    resume; no header on publish; subscriber does not resume.
- **Live,** with the stack up and the app (`dev,otel`) on throwaway Postgres,
  Redis and RabbitMQ containers:
  - Tempo returned the `POST /issues` trace with **40 spans**: `http post
    /issues`, Postgres `query`/`result-set`/`connection`, Redis `evalsha`,
    `nexus.event.delivery [outbox]`, `publish`, and
    `nexus.event.delivery [broker]`.
  - Prometheus had 137 series, including
    `nexus_event_delivery_milliseconds_count` by event type and transport,
    the HTTP histograms, Hikari, cache and rate-limit counters.
  - Loki had the worker's "deployment finished" record with `trace_id`
    (equal to the console line's), `span_id`, `user_id`, `tenant_id` and
    `event_id`.
  - Grafana had the 3 datasources provisioned.

## Consequences
- **9.3** builds dashboards on these series. The Postgres, Redis and RabbitMQ
  *server* metrics (locks, memory, queue depth) need their exporters, which
  belong to 9.3.
- Every Postgres statement is a span, which is noisy but useful locally. A
  production setup would lower `management.tracing.sampling.probability`
  (1.0 today).
