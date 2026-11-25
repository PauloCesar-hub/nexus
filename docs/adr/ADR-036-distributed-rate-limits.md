# ADR-036 - Distributed rate limits: Redis + Lua, per user and per tenant

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 7.2: a Redis-backed limiter (a Lua script for atomicity), applied per
user, per tenant and per IP, answering `429` with `Retry-After`.

The in-memory limiters of ADR-035 are per process. With N api instances
(ADR-030/032), each one grants the whole budget, so the effective limit is
N times the configured one.

## Decision

### Store: `nexus.rate-limit.store` = `local` | `redis`
- The default follows `nexus.realtime.fanout`. This is the same rule as
  realtime (ADR-032) and cache invalidation (ADR-033): more than one process
  needs `redis`. The docker profile therefore uses Redis.
- `RateLimiterFactory` (in `shared.application.ratelimit`) builds limiters by
  name. The rest of the code never knows which store is behind them.

### Redis: one Lua script per decision
- Two scripts, `ratelimit/token_bucket.lua` and
  `ratelimit/sliding_window.lua`. They run the ADR-035 algorithms
  server-side.
- **Atomic:** read, decide and write happen in one script. No lock and no
  WATCH, and two instances can never both take the last token. Tested with
  two connections and 400 concurrent calls: exactly the budget passes.
- **Time is Redis `TIME`,** never the JVM clock. Instances with skewed clocks
  still agree.
- **One hash per key** (`nexus:rl:<name>:<key>`). A script touches only the
  key it is given, so it is Redis Cluster-safe.
- **The TTL is the moment the state becomes indistinguishable from a fresh
  key:**
  - for the bucket, when it would be full again;
  - for the sliding window, two windows.
  - Memory therefore cleans itself, with no sweeper.
- `Spring Data Redis` is allowed in `infrastructure.ratelimit` (R4 extended,
  as for `infrastructure.messaging`). JPA and repositories are still banned
  there.

### When Redis fails: per-instance limits (`FallbackRateLimiter`)
- **Not fail-open.** A Redis outage would lift every limit, possibly while
  someone is causing it.
- **Not fail-closed.** An outage of a non-critical dependency would take the
  whole API down. Redis is already not part of readiness (ADR-032).
- **Degraded:** while Redis fails, each instance limits locally with the same
  algorithm and parameters, so N instances allow up to N times the limit.
- **A circuit breaker:** after a failure, Redis is not asked again for 5 s. A
  hung Redis costs one timeout per interval per instance, not one per
  request.
- Metric: `nexus.ratelimit.fallback{limiter}`.

### Where each limit applies

| Scope | Where | Algorithm | Default |
|---|---|---|---|
| per IP | `AuthRateLimitFilter`, the public `/auth/*` routes | fixed window, in memory (ADR-023); moves to this store in 7.3 | per route |
| per user | `ApiRateLimitFilter`, `HIGHEST_PRECEDENCE + 15`, every authenticated request | token bucket | 200 burst, 50/s |
| per tenant | `TenantRateLimit`, charged in `OrganizationAccessService` when access is **granted** | token bucket | 2000 burst, 500/s |

- **Per user, before idempotency (+20):** a refused request never opens a
  transaction or reserves an `Idempotency-Key`. The key is the principal's id,
  never anything the client chooses.
- **Per tenant, only after access is GRANTED.** Keying on the organization in
  the path, before the access check, would be a cross-tenant DoS: anyone with
  an account could spend a victim tenant's budget with requests that only ever
  get 404. Tested: an outsider's 404s leave the victim's budget intact.
  - The tenant is charged once per HTTP request, through a request attribute.
  - Work outside a request is never charged: outbox consumers, realtime
    broker threads and mail.
  - A refusal throws `RateLimitExceededException` inside the request's
    transaction. `GlobalExceptionHandler` maps it to 429, and nothing the
    request did commits.
- **A 429 is transient for `Idempotency-Key`,** like a 5xx: the key is
  released and the response is not stored. Before this change a 4xx after a
  rollback was stored, so a tenant 429 would have answered every retry with
  that key for 24 h. This was caught while writing the test.

### One response
`429 rate_limited` with the usual `ProblemResponse` body and `Retry-After` in
whole seconds, rounded **up** and never 0 (a 0 invites a retry storm). All
three scopes use the same body. Clients key on the code and never learn which
scope refused them.

### Metrics
`nexus.ratelimit.decisions{limiter, outcome}`. The key (user, tenant, IP) is
never a tag, because its cardinality is unbounded.

## Consequences
- Every authenticated request now pays one Redis round trip. Requests that
  reach an organization pay a second one. Measured: about 220 µs p50 and
  0.3–0.6 ms p99 per decision, and about 30k decisions/s per instance (Docker
  Desktop, macOS: an upper bound). That is about 2000x the in-memory cost, and
  still small next to a request that queries Postgres. If it ever matters, a
  local pre-check can absorb most calls.
- The defaults are generous on purpose. They stop floods, not normal use, and
  they are tunable per environment (`NEXUS_RATE_LIMIT_*`).
- Tests run with the limits on but out of reach (`application.properties`).
  `ApiRateLimitIntegrationTest` sets real, small budgets and a Redis
  Testcontainer.
- 7.3 moves the per-IP auth limits onto this store, using a sliding window.
