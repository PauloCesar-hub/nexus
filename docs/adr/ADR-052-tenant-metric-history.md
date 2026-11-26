# ADR-052 - Tenant metric history in Grafana Mimir, one tenant per organization

**Status:** Accepted
**Date:** 2026-11-25

## Context

`get_metrics` (ADR-050) could only say what a project monitors: its alert
rules. Samples pushed to `POST /projects/{id}/metric-samples` were evaluated
against the rules and discarded (ADR-040). The owner asked for real values,
from the observability backend rather than the operational database.

**The platform Prometheus cannot serve them.**
- It holds platform metrics, aggregated across all customers.
- ADR-048 forbids organization, project and user ids as tags: cardinality, and
  telemetry with different readers.
- So a customer asking "how many errors?" would get every customer's errors,
  which is a cross-tenant leak.

**Tenant data needs a store that isolates tenants itself.**

## Decision

### Store: Grafana Mimir, tenant = organization
- **`nexus.metrics.history.store`:**
  - `none` is the default: today's behaviour, values unavailable;
  - `mimir` keeps history in Mimir;
  - anything else fails startup.
- **Every call carries `X-Scope-OrgID: <organization id>`.** The id comes from
  the server-side scope, never from a client or the model.
  - Mimir keeps tenants apart: another tenant's query returns nothing, and a
    request without a tenant gets 401. This was verified against Mimir 3.2.6
    before writing code, and is tested against a real Mimir in CI.
  - Within a tenant, series carry `project_id` and `environment_id` labels.
    Every query filters on the scope's `project_id`, so a sibling project in the
    same organization is invisible too (tested).
- **Mimir TRUSTS `X-Scope-OrgID`.** Anyone who can reach it can read any
  tenant. So:
  - it must be reachable ONLY from Nexus: compose binds `127.0.0.1`, and
    production puts it on a private network or behind an authenticating
    gateway;
  - **it is NOT a Grafana datasource.** Platform staff do not browse customer
    data.
- **Per-tenant limits** (series, ingestion rate) mean one noisy organization
  cannot fill the store. Retention is 30 days.

### Writes: after commit, best effort, off the request thread
- `MetricSampleService` publishes `MetricSampleAccepted`, a domain event, once
  the sample has passed validation and its rules have been evaluated.
- `MetricHistoryWriter` consumes it **AFTER_COMMIT**, on its own executor
  (`metricHistoryExecutor`: 2 threads, a queue of 1,000):
  - a rolled-back ingest (archived project, invalid input) leaves no history;
  - ingestion never waits for Mimir;
  - a full queue **drops and counts** (`nexus.metrics.history{operation=write,outcome=dropped}`)
    instead of slowing the API.
- **Format:** OTLP/HTTP JSON gauges, so no protobuf or snappy dependency.
  Mimir translates dots to underscores (`http.error_rate` is stored as
  `http_error_rate`). Names that differ only by `.` versus `_` share a series.
- **The database stays the truth** for incidents. History is extra: losing it
  never changes what a rule decided.

### Reads: one server-built query, no connection held
- `IncidentDigest.metrics(project, caller, metric?, window)`:
  1. **One short read-only transaction:** the caller's visibility (boolean,
     `empty()` on refusal) plus the rules and their open incidents.
  2. **Then the HTTP query, holding no pool connection.** A first version read
     the rules outside any transaction to avoid that, and the real-Mimir test
     caught the JPA failure.
- **The query:** `label_replace(<f>_over_time(name{project_id="<scope>"}[<w>s]),"stat",...) or ...`,
  for last, min, max, avg and count, in ONE round trip.
  - The metric name is validated twice: by the domain rule, and by the adapter
    against `^[a-z][a-z0-9_]{0,63}$`.
  - The window comes from a closed set (15m, 1h, 6h, 24h).
  - **No caller or model text ever reaches PromQL.**
- **Failures are unavailable, never errors.** Timeout, connection, 5xx, an
  oversized or unreadable reply: `valuesAvailable: false` with the rules
  intact, counted in `nexus.metrics.history{operation=read,outcome}`. Mimir
  being down never fails a question to the assistant.
- **Bounded:** a 1 s connect timeout, one 3 s deadline per call, and a 1 MiB
  cap enforced while reading. `CappedBodySubscriber` moved to
  `shared.infrastructure.http` and is shared with the AI adapter.

### `get_metrics` (ADR-050)
- **Arguments:** `metric` (optional, a validated name) and `window` (default
  1h).
- **Result:** `{window, valuesAvailable, rules[], series[{metric, environmentId,
  last, min, max, avg, samples}]}`.
- **Without `metric`:** the metrics the rules watch, at most 10.

## Consequences
- One more service to run where history is wanted: compose profiles `metrics`
  and `observability`. Off by default.
- **History is per instance of Mimir:** production needs object storage, not
  the filesystem config used in development.
- **Not done:**
  - raw series or charts (summaries only);
  - history for samples pushed before this change;
  - deleting a tenant's series when an organization is deleted. Organizations
    are not hard-deleted today; when they are, Mimir's tenant deletion API is
    the tool.
