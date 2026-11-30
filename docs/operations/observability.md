# Running with observability (ROADMAP 9.2, ADR-045)

```bash
# 1. The stack: collector, Tempo, Loki, Prometheus, Grafana (all on 127.0.0.1)
docker compose --profile observability up -d

# 2a. The app in compose, exporting to it (the dev JWT secret is refused with `otel`)
export NEXUS_JWT_SECRET="$(openssl rand -base64 48)"
NEXUS_SPRING_PROFILES=docker,otel docker compose --profile app up -d

# 2b. ...or from the IDE / a shell
NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true \
NEXUS_OTEL_COLLECTOR=localhost NEXUS_JWT_SECRET="$(openssl rand -base64 48)" \
  ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev,otel
```

| What | Where |
|---|---|
| Grafana (Explore: Tempo / Loki / Prometheus) | http://localhost:3001 |
| Tempo API | http://localhost:3200 (e.g. `/api/traces/<trace id>`) |
| Prometheus | http://localhost:9090 |
| Loki API | http://localhost:3100 |

Useful starting points:
- **A request's whole story:** take a `trace_id` from a log line (console
  `[nexus-api,<trace>,<span>]`, or the `trace_id` field in Loki) and open it
  in Tempo. The HTTP span, its Postgres and Redis calls, and every event
  delivery it caused (outbox, then broker) are in one trace.
- **Logs of one tenant:** `{service_name="nexus-api"} | tenant_id="<org id>"`
  in Loki.
- **Event delivery latency:**
  `histogram_quantile(0.95, sum by (le, event_type) (rate(nexus_event_delivery_milliseconds_bucket[5m])))`.

Every Postgres statement is a span (SQL with `?`, never values). Sampling is
100 % locally (`management.tracing.sampling.probability`).

**Only queries are observed** (`jdbc.includes: QUERY`, ADR-064). Connection and
ResultSet observations cost about a fifth of the CPU under load. For a diagnosis
that needs them, set `JDBC_INCLUDES=CONNECTION,QUERY,FETCH` for that run.

**Dropped messages:** `nexus_pubsub_dropped_total{listener}` greater than 0 means
a Redis Pub/Sub listener's queue (10,000 messages) was full. Realtime pushes or
remote cache evictions were dropped (best effort, ADR-064).

## Dashboards (ROADMAP 9.3, ADR-046)

Grafana opens on **Nexus - API**. The folder "Nexus" also has **Database**,
**Redis and caches**, **RabbitMQ** and **Business** (ADR-048: business events,
409s by code, login failures, throttling, deployments and incidents). They are provisioned from
`infra/observability/grafana/provisioning/dashboards/nexus/*.json` and
read-only in the UI: change the JSON in a PR.

The infrastructure panels come from `postgres-exporter`, `redis-exporter` and
RabbitMQ's own Prometheus plugin (`/metrics/per-object`), all in the
`observability` profile. A `.dlq` queue with messages in it means an event
failed every retry and needs a human.

## AI provider (ROADMAP 10.1, ADR-049)

With `NEXUS_AI_PROVIDER=ollama`, every model call is timed as
`nexus.ai.requests{provider, model, outcome}`. The outcome is `text`,
`tool_calls`, or a failure reason (`timeout`, `connection`, `http_status`,
`too_large`, `unreadable`). Token usage is `nexus.ai.tokens{provider, model, kind}`.
Prompts and replies are never logged, traced or tagged: they are tenant data.
Each assistant tool call counts in `nexus.ai.tool.calls{tool, outcome}`. Many
`forbidden` or `invalid_arguments` outcomes can mean someone is trying prompt
injection.

## Tenant metric history (ADR-052)

Customer metric samples (`POST /projects/{id}/metric-samples`) can be kept in
**Grafana Mimir**, one tenant per organization, so the assistant's
`get_metrics` can report real values:

```bash
docker compose --profile metrics up -d mimir            # 127.0.0.1:9009
NEXUS_METRICS_HISTORY=mimir ./mvnw spring-boot:run ...  # NEXUS_MIMIR_URL defaults to http://localhost:9009
```

This is **customer data, not platform telemetry**:
- it is deliberately not a Grafana datasource;
- Mimir trusts the `X-Scope-OrgID` header, so never expose it beyond the Nexus
  network.

Health counters: `nexus.metrics.history{operation=write|read, outcome}`. A
growing `dropped` or `failed` count means history is being lost. Rule
evaluation and incidents are unaffected.

## Alerts -> incidents (ROADMAP 9.4, ADR-047)

Prometheus evaluates `infra/observability/alert-rules.yml`; Alertmanager
(http://localhost:9093) delivers firing and resolved alerts to the API, which
opens incidents in an **operations project**. Set the same token on both
sides, and tell the API where to open incidents:

```bash
export NEXUS_ALERTMANAGER_TOKEN="$(openssl rand -hex 24)"
export NEXUS_ALERTING_ORGANIZATION_ID=<the operators' organization id>
export NEXUS_ALERTING_PROJECT_ID=<a project in it, e.g. "Platform">
```

- Without a token the webhook does not exist (404).
- With a token but no valid project it answers 503, and Alertmanager retries.
- A resolved alert adds a note; people resolve the incident.

## Resilience signals (ROADMAP 13.4, ADR-066)

| Signal | Meaning |
|---|---|
| `nexus.outbox.lag` (seconds) | Age of the oldest event that is neither delivered nor dead. |
| `NexusOutboxLagging` (lag > 60 s for 2 min) | The relay, the worker, the broker or a consumer is behind. |
| `nexus.outbox.dead` | Outbox events that will never be delivered without someone's help. |
| `NexusOutboxDeadEvents` (dead > 0 for 1 min) | Someone must fix the cause and replay them. |
| `nexus.pubsub.dropped{listener}` | Best-effort Redis publishes (realtime, cache invalidation) dropped while Redis was unreachable. |
| 503 `database_unavailable` | A transient database failure, including a full disk, never a 500. |

**What to do for each alert:** see the [runbooks](runbooks.md).

**`nexus.outbox.lag`.**
- Every role publishes it, so a dead worker still raises the alert.
- It is NaN while the database cannot be read.

**`NexusOutboxLagging`.** It fires about 3 minutes after the worker dies.

**Outage logs.** An outage of the broker, of the database seen by the relay, or of Redis seen by
a publisher logs one WARN at the start. The end logs one INFO with its duration ("available
again after N s"). Look for that pair, not for a flood.
