# Data, migrations and configuration

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Data and migrations

Flyway owns the schema; Hibernate runs with `ddl-auto: validate` and never
generates DDL. Migrations are append-only (**next: `V34__`**). Never edit an
applied migration.

| Version | Adds |
|---|---|
| `V1` | Baseline: users, organizations, roles, permissions, members, projects, issues, comments, labels, audit |
| `V2` | Seed `OWNER`, `ADMIN`, `MEMBER` |
| `V3` | Composite keyset indexes; drops redundant single-column indexes |
| `V4` | Seed permissions and the role → permission matrix |
| `V5` | Member listing index |
| `V6` | Project visibility + `project.manage` |
| `V7` | Drop the unused `issue_assignees` (ADR-006) |
| `V8` | Comment `version` + listing index; case-insensitive label names; colour check |
| `V9` | `projects.archived_at`, `issues.deleted_at/deleted_by` |
| `V10` | Issue numbers, per-project counter, backfill, uniqueness |
| `V11` | Account tokens, e-mail-verified and password-changed timestamps |
| `V12` | Refresh-token families |
| `V13` | External identities keyed by `(issuer, subject)` |
| `V14` | Label version |
| `V15` | `login_throttles` + window index |
| `V16` | Audit: nullable tenant, append-only triggers, `audit.read`, `(tenant_id, occurred_at, id)` index |
| `V17` | `outbox_events` + partial pending/published indexes |
| `V18` | Account-token issuance index (cooldown covers used and pending tokens) |
| `V19` | Project grants bound to the organization membership that authorised them (`ON DELETE CASCADE`) |
| `V20` | `processed_events` and `idempotency_keys` (ADR-028) |
| `V21` | `notifications` + inbox/unread/tenant indexes + `uq_notifications_event_recipient` |
| `V22` | `environments` + per-project uniqueness (ADR-038) |
| `V23` | `deployments` + `deployment_transitions`; partial unique index on in-flight deployments (ADR-039) |
| `V24` | `alert_rules`, `incident_counters`, `incidents`, `incident_timeline` (ADR-040) |
| `V25` | `teams` + `team_members` + `team.manage` (ADR-041) |
| `V26` | `automations` + `automation_runs`; incidents gain `automation_id` (ADR-042) |
| `V27` | `outbox_events.trace_parent`: the W3C `traceparent` of the span that wrote the event, so delivery continues the same trace (9.2) |
| `V28` | Incidents opened by platform alerts, at most one unresolved per alert (ADR-047) |
| `V29` | Full-text search over issues (ADR-053) |
| `V30` | `issue_embeddings` with pgvector (ADR-054) |
| `V31` | Partial index on dead outbox events, created `CONCURRENTLY` (ADR-066) |
| `V32`, `V33` | Dismissing dead outbox events: columns and constraint, then its validation (ADR-066) |

Migrations after V30 must be zero-downtime (ADR-060). Read [migrations.md](../operations/migrations.md)
before writing or deploying one.

Operational caveat ([`docs/operations/flyway-upgrade.md`](../operations/flyway-upgrade.md)):
a development build used `V16` for the token index; a database that applied it
will fail `validate` with a checksum mismatch. Read that file before deploying.



## Configuration

Defaults live in `apps/api/src/main/resources/application.yml`; the `docker`
profile overrides hostnames and fan-out in `application-docker.yml`.

| Variable | Default | Notes |
|---|---|---|
| `NEXUS_JWT_SECRET` | dev-only value | **Required** outside `dev`/`test`, at least 32 bytes |
| `NEXUS_JWT_EXPIRATION_MINUTES` | `15` | Access-token lifetime |
| `NEXUS_REDIS_PASSWORD` / `NEXUS_REDIS_TLS` | empty / `false` | Both required outside dev/test profiles if Redis is used ([guide](../operations/data-stores.md)) |
| `NEXUS_ALLOW_UNPROTECTED_DATA_STORES` | `false` | Starts without protected PostgreSQL and Redis. Local stacks and labs only |
| `NEXUS_OIDC_ISSUER` | empty | Enables external OIDC when set |
| `NEXUS_OIDC_AUDIENCE` | `nexus-api` | Required `aud` on external tokens |
| `NEXUS_OIDC_JWKS_URI` | empty | HTTPS (HTTP allowed only for loopback/compose) |
| `NEXUS_MAIL_HOST` / `PORT` / `FROM` | `localhost` / `1025` / `Nexus <no-reply@nexus.local>` | SMTP relay |
| `NEXUS_MAIL_USERNAME` / `PASSWORD` / `STARTTLS` | empty / empty / `false` | SMTP login and required TLS (ADR-019). A real relay needs all three |
| `NEXUS_APP_BASE_URL` | `http://localhost:3000` | Base URL used in e-mail links |
| `NEXUS_DB_CONNECTION_TIMEOUT_MS` | `3000` | Hikari connection timeout (pool of 10) |
| `NEXUS_REDIS_HOST` / `PORT` | `localhost` / `6379` | Rate limits, cache bus, fan-out |
| `NEXUS_RABBIT_HOST` / `PORT` / `USER` / `PASSWORD` | `localhost` / `5672` / `nexus` / `nexus_local_dev` | Broker |
| `NEXUS_RUNTIME_ROLES` | `api,worker` | `api`, `worker` or `api,worker`. Any other value stops startup |
| `NEXUS_MESSAGING_ENABLED` | absent (off) | Enables RabbitMQ transport and subscriptions |
| `NEXUS_REALTIME_FANOUT` | `local` | `redis` required with split roles or replicas |
| `NEXUS_CACHE_ENABLED` | `true` | `false` turns caches into pass-through |
| `NEXUS_CACHE_INVALIDATION` | follows fan-out | `redis` across processes |
| `NEXUS_RATE_LIMIT_STORE` | follows fan-out | `redis` across processes |
| `NEXUS_RATE_LIMIT_USER_CAPACITY` / `REFILL` | `200` / `50` | Tokens per user, tokens/second |
| `NEXUS_RATE_LIMIT_TENANT_CAPACITY` / `REFILL` | `2000` / `500` | Tokens per organization, tokens/second |
| `NEXUS_DEPLOYMENT_EXECUTOR` | `simulated` | Real integrations replace the executor |
| `NEXUS_OTLP_METRICS_EXPORT` | `false` | The `otel` Spring profile turns metrics export on. See [observability](../operations/observability.md) |
| `NVD_API_KEY` | — | CI secret for the OWASP scan |
| `SPRING_PROFILES_ACTIVE` | none | `dev` allows the dev secret; `docker` refuses it |

Added after roadmap 9.4:

| Variable | Default | Notes |
|---|---|---|
| `NEXUS_RATE_LIMIT_REDIS_TIMEOUT` | `250ms` | Timeout of the rate limiters' own Redis connection (ADR-066) |
| `NEXUS_FORWARD_HEADERS` / `NEXUS_TRUSTED_PROXIES` | `none` / empty | Trust `X-Forwarded-For` only from these proxies (ADR-056) |
| `NEXUS_FLYWAY_LOCK_TIMEOUT` | `5s` | How long a migration waits for a lock (ADR-060) |
| `NEXUS_FLYWAY_BASELINE_ON_MIGRATE` | `false` | Flyway baseline for an existing database that Flyway does not manage |
| `NEXUS_OTEL_COLLECTOR` | `otel-collector` | Collector host, used by the `otel` profile (ADR-045) |
| `NEXUS_ALERTMANAGER_TOKEN` | empty | Empty means the alert webhook does not exist (ADR-047) |
| `NEXUS_ALERTING_ORGANIZATION_ID` / `NEXUS_ALERTING_PROJECT_ID` | empty | Where platform alerts open incidents |
| `NEXUS_METRICS_HISTORY` / `NEXUS_MIMIR_URL` | `none` / `http://localhost:9009` | Metric history in Mimir (ADR-052) |
| `NEXUS_AI_PROVIDER` | `none` | `ollama` turns the assistant on. Every `NEXUS_AI_*` variable is for the AI features: see [ai.md](../operations/ai.md) and `application.yml` |
| `NEXUS_OPENAPI_ENABLED` | `false` | Serves `/v3/api-docs`, never publicly (ADR-051) |

Application properties worth knowing:

| Property | Default | Meaning |
|---|---|---|
| `nexus.security.login-throttle.max-attempts` | `5` | Per e-mail, per window |
| `nexus.security.login-throttle.window` | `15m` | Fixed window |
| `nexus.security.credential-cleanup.enabled` / `.interval` | `true` / `1h` | Deletes tokens of ended sessions and ended throttles, on workers only (ADR-071) |
| `nexus.security.rate-limit.enabled` | `true` | Per-IP filter on public auth routes |
| `nexus.outbox.relay.enabled` | `true` | Off in tests for determinism |
| `nexus.outbox.relay.poll-interval` | `500ms` | Relay polling |
| `nexus.outbox.relay.batch-size` | `100` | Events per drain |
| `nexus.outbox.relay.max-attempts` | `10` | Then the row is dead |
| `nexus.outbox.retention` | `7d` | Delivered rows purged (dead rows kept) |
| `nexus.outbox.cleanup-interval` | `1h` | Retention cleanup, also purges `processed_events` |
| `nexus.messaging.enabled` | absent (off) | RabbitMQ transport; see [Broker transport](events.md#broker-transport) |
| `nexus.deployment.executor` | `simulated` | Executor bean selection |
| `nexus.cache.enabled` | `true` | Cache-aside on/off |
| `nexus.realtime.fanout` | `local` | `local` or `redis` |
| `nexus.rate-limit.store` | follows fan-out | `local` or `redis` |

Production notes:

- The pool is 10 connections. Never call a `REQUIRES_NEW` method from inside a
  transaction on a hot path: each request would hold two connections and a burst
  deadlocks the pool (ADR-023). That is why `ThrottledLogin` commits the
  independent part first.
- Never catch an exception thrown by another `@Transactional` bean and carry on:
  it marks the transaction rollback-only and your writes vanish at commit. Use
  boolean checks (`canSee`, `isMember`, `hasPermission`).
- A test that starts an extra application instance passes properties as
  **command-line args** (builder `.properties()` are lowest precedence) and
  asserts the datasource first — one test once migrated a developer's local DB.
