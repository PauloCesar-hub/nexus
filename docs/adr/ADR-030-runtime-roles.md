# ADR-030 - One artifact, two runtime roles: api and worker

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 5.5 asks whether the event consumers (the outbox relay, the RabbitMQ
subscriptions and the notification consumer) should keep running inside the
API process or move to a separate deployable. ADR-001 names consumers as the
first candidate for "selective extraction".

| Option | Problem |
|---|---|
| Everything in one process, always | HTTP latency and background work compete for CPU, connections and memory; one slow consumer degrades the API; they cannot scale separately |
| A separate worker **codebase** / module | Two builds, duplicated wiring, shared domain code to keep in sync: microservice costs before microservice benefits (ADR-001) |
| **Same artifact, role chosen at startup** | chosen |

## Decision
- **One property:** `nexus.runtime.roles` (env `NEXUS_RUNTIME_ROLES`), a subset
  of `api,worker`. **The default is `api,worker`**: one process does
  everything, which keeps local development and small deployments simple.
- **`api`** serves the HTTP API. Requests still write to the outbox in their
  own transaction.
- **`worker`** runs the outbox relay (`OutboxRelay` scheduling) and the broker
  listener containers (every `EventSubscription`).
- **A worker-only instance keeps its HTTP server for health probes only.**
  `WorkerOnlyFilter` (order `+2`, before authentication) answers 404 for
  every path except `/actuator/health` and `/actuator/health/*`, so nothing of
  the API is reachable through a worker by mistake.
- **An api-only instance never relays or consumes,** even with
  `nexus.outbox.relay.enabled=true`: the role wins. It logs a startup WARN,
  because without a worker on the same database, events are written but
  never delivered.
- **Unknown or empty roles refuse to start.**
- **Docker compose** gets opt-in `api` and `worker` services (compose profile
  `app`, both built from `apps/api`):
  - `docker compose --profile app up -d` runs the full topology;
  - `--scale worker=N` adds workers;
  - plain `docker compose up -d` still starts infrastructure only.
  - `NEXUS_JWT_SECRET` defaults to empty. Required-variable syntax (`:?`)
    would break interpolation of the whole file, infrastructure included. An
    empty secret makes the API refuse to boot (ADR-009), which is the right
    place to fail.

## Why this is safe to scale
- **Several workers:** the relay claims with `FOR UPDATE SKIP LOCKED` and
  leases (ADR-025). RabbitMQ spreads a queue across consumers (competing
  consumers). `processed_events` absorbs duplicates (ADR-028).
- **Several API instances:** they are stateless (JWT), and idempotency keys
  live in Postgres (ADR-028).
- **Separate deployables later:** if that is ever needed, the boundary is
  already drawn. The extraction is a build change, not a redesign.

## Verification
- `RuntimeRolesTest` covers parsing (case and space insensitive) and the
  refusal of unknown or empty roles.
- `RuntimeRolesIntegrationTest` covers both modes:
  - **worker-only:** `/actuator/health` and its readiness probe answer 200;
    `/auth/login` and `/me` answer 404; the scheduled `poll()` delivers the
    outbox;
  - **api-only:** the API is served, and `poll()` never delivers, even with
    the relay property on.
- `docker compose config` was checked with and without `--profile app`.
- Mutation testing killed 4 of 4 mutants:
  - the relay ignoring the role;
  - a worker serving the API;
  - a worker blocking health;
  - an unknown role accepted.
