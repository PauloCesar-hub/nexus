# ADR-046 - Dashboards as code, every query proven against live data

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 9.3 asks for dashboards:
- **API:** rps, p50/p95/p99, errors;
- **DB:** connections, query latency, locks, slow queries;
- **Redis:** hit rate, memory, ops;
- **RabbitMQ:** queue depth, consumer and publish rate, retries, DLQ.

The app's own metrics (ADR-045) cover its side. Locks, Redis memory and queue
depth live in the servers.

## Decision

- **Exporters** in the `observability` compose profile:
  - `postgres-exporter` v0.16.0 for backends, locks by mode, the longest
    transaction, deadlocks and rollbacks;
  - `redis_exporter` v1.66.0 for keyspace hits and misses, memory, commands
    and clients;
  - RabbitMQ's built-in `rabbitmq_prometheus` plugin, scraped at
    `/metrics/per-object` for per-queue series, so every queue's `.retry` and
    `.dlq` are visible.
- **Prometheus scrapes the collector with `honor_labels: true`,** so the app's
  series keep `job="nexus-api"` (its `service.name`) instead of
  `job="otel-collector"`.
- **Four dashboards, provisioned as JSON** in
  `infra/observability/grafana/provisioning/dashboards/nexus/`. They are
  versioned with the code and read-only in the UI (`allowUiUpdates: false`):
  a change goes through a PR.
  - **Nexus - API** (Grafana's home):
    - rps (total and by status);
    - latency p50/p95/p99;
    - the 5xx ratio and the 4xx rate;
    - the 5 slowest routes by p95;
    - event deliveries by type and transport;
    - rate-limit refusals by limiter.
  - **Nexus - Database:**
    - Hikari active, idle and pending connections;
    - app-side query p95 (the JDBC spans' timer) and connection-acquire p95;
    - Postgres backends by state;
    - locks by mode;
    - the longest running transaction;
    - deadlocks and rollbacks per second.
  - **Nexus - Redis and caches:**
    - keyspace hit rate, memory, commands/s (total and top 5), clients;
    - the app caches' hit rate, loads and invalidations (ADR-033/034).
  - **Nexus - RabbitMQ:**
    - depth of the main queues (ready plus unacked);
    - `.retry` queues waiting;
    - **`.dlq` queues, which need a human**;
    - publish and manual-ack deliver rates;
    - consumers per queue;
    - the app's broker deliveries and failures.
- **"Slow queries" without `pg_stat_statements`.** It would need
  `shared_preload_libraries`, a change to the developer's Postgres. Instead
  the dashboard combines two things:
  - the longest running transaction (`pg_stat_activity`), which is what holds
    locks and connections;
  - the per-statement latency measured by the app.
  Real top-N statements via `pg_stat_statements` remain an option for a
  production Postgres.
- **A ratio must read 0, not "No data", when nothing failed.** `x / y` with an
  empty `x` is empty in PromQL, so the 5xx ratio and the broker-failure
  series use `or vector(0)`.

## Verification
- The whole system ran as an **isolated** compose project (`-p nxv`): api,
  worker, Postgres, Redis, RabbitMQ, the observability stack and the
  exporters. A throwaway override removed fixed container names and
  infrastructure host ports, so nothing touched the developer's containers or
  database. It was torn down with its volumes afterwards.
- Load: 2 minutes, **19,410 requests**, spread over 200, 201, 202, 400, 401,
  404, 409 and 429:
  - reads and writes;
  - 404s and 400s;
  - login spam up to 429s;
  - deployments through RabbitMQ.
- **Each of the 39 panel queries was evaluated against Prometheus.** 31
  returned data first time. The 8 that did not had two causes:
  - RabbitMQ names guessed with a `detailed_` prefix, which belongs to another
    endpoint. They were corrected from the scraped metric names.
  - Ratios that were empty because there were no errors; fixed with
    `or vector(0)`.
  - After the fixes, **39/39 return data**.
- Grafana loaded the 4 dashboards in the "Nexus" folder. A p95 query through
  Grafana's own datasource proxy returned about 8 ms under that load.
- **Not done:** a visual check of every panel's rendering. The queries are
  proven; the layout is generated and plain (two panels per row).

## Consequences
- 9.4 turns some of these series into alert rules that feed incident
  auto-creation (8.3).
- Changing a dashboard means editing the JSON. The generator used to write
  them is not in the repository: the JSON is the source of truth.
