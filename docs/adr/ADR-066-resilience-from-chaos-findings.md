# ADR-066 - Resilience from the chaos findings: short timeouts, hand-offs, backoff, one log per outage

**Status:** Accepted
**Date:** 2026-11-27

## Context

The chaos lab (ADR-065, `docs/chaos/2026-11-27-chaos.md`) ran 9 faults, twice each. No
acknowledged write was lost, and the API recovered within 1 s of every fault's removal. It also
found six problems:

| | Problem |
|---|---|
| F1 | A dead or hung Redis froze the API for about 4 s, and held pooled connections meanwhile |
| F2 | A hung Redis stalled event delivery: the backlog grew to about 2,000 events |
| F3 | A lost pod cost up to 10 s of near-zero throughput: the ingress' 5 s connect timeout |
| F4 | A full disk answered some writes 500 instead of 503, and outlasted the retry budget, so events reached the DLQ |
| F5 | A dead worker was invisible |
| F6 | A dead broker logged one WARN per event per retry: 3,226 lines in 60 s |

ROADMAP 13.4 names four resilience patterns: circuit breakers, retries with jitter, timeouts and
bulkheads. Each finding gets the one that removes its root cause, and no more.

## Decision

**F1. A timeout fitted to the call: the rate limiters get their OWN Redis connection**
(`RateLimitRedis`).
- **Command and connect timeout: 250 ms** (`nexus.rate-limit.redis-timeout`).
- **While the connection is down, commands are REJECTED at once** instead of queued until the
  timeout. A dead Redis then opens the breaker (ADR-036) on the first call.
- **Why 250 ms:** a rate decision takes under a millisecond. One that takes longer than 250 ms is
  not worth a request's wait.
- **Not a `RedisConnectionFactory` bean.** A second one would make Spring Boot's
  auto-configured factory back off, and realtime and caches with it.
- **The tenant limit still waits inside the access check's transaction.** It is now bounded at
  250 ms, and only until the breaker opens. Moving the charge out of the transaction would split
  "charged only when access is granted" across two places, so we did not do it.

**F2. Bulkhead: best-effort publishes never run on the committing thread**
(`BestEffortRedisPublisher`).
- **Realtime pushes and cache-invalidation broadcasts** go to ONE thread with a bounded queue
  (ADR-064's executor). That keeps publish order, and a full queue drops.
- **A breaker drops for 5 s after a failure** without asking Redis; then one message probes it.
- **Every drop counts** in `nexus.pubsub.dropped{listener}`.
- **Why:** `afterCommit` runs before the transaction's connection returns to the pool, and on
  the event's delivery thread. A hung Redis therefore slowed two things that are not best effort:
  the pool and event delivery.
- **What a drop costs:** a missed realtime push (clients refetch; the database is the truth,
  ADR-031), or another instance stale up to the cache TTL. That is ADR-033's documented degraded
  mode.

**F3. The ingress' connect timeout is 1 s.**
- **Where:** in the base Ingress, as ingress-nginx annotations, enforced by
  `infrastructure/kubernetes/test/policy.py`. For another controller, the overlay sets the
  equivalent (`infrastructure/kubernetes/README.md`).
- **Why 1 s:** a lost pod's IP does not refuse; it does not answer. A pod on the cluster network
  connects in well under a millisecond.
- **The chaos lab reads the value from the manifest,** so it measures what Kubernetes runs.
- **No app change.** Readiness still takes the pod out after 2 probes.

**F4. Transient database failures are 503, and retries back off exponentially with jitter.**
- **`DatabaseFailures.isUnavailable`** looks for these SQLSTATEs in the cause chain:
  - `08` connection;
  - `53` insufficient resources: disk, memory, connections;
  - `57P` shutdown;
  - `58` I/O.

  `GlobalExceptionHandler` and `IdempotencyKeyFilter` both answer these as 503. Hibernate had
  surfaced a full disk as a generic `JpaSystemException`, a 500.
- **Subscription retries.**
  - After failed attempt n, the message waits `first x 3^(n-1)`, capped at 10 min, minus up to
    25 % jitter (per-message `expiration`).
  - There is one retry queue per delay (`<queue>.retry.<ms>ms`), because a queue's TTL is fixed
    once declared.
  - Notifications and deployments get 8 attempts from 10 s, a budget of about 37 minutes. Before,
    it was 5 x 10 s, about 40 s.
  - **Expand/contract:** the old fixed-delay `.retry` queue is still declared, so the previous
    release can keep forwarding to it during a rolling update. It is removed once no release uses
    it.
- **The relay's database outage is logged once** (see F6) instead of as an ERROR with a stack
  trace on every poll.

**F5. `nexus.outbox.lag`, plus the `NexusOutboxLagging` alert.**
- **The gauge** is the age of the oldest undelivered event, refreshed every 15 s.
- **It runs on EVERY instance, api role included.** An alert about a dead worker cannot depend
  on the worker.
- **The alert** fires when the lag stays above 60 s for 2 minutes (severity high). It covers a
  dead worker, a dead broker and slow consumers.
- **The cost** is one query on the partial `idx_outbox_pending` index per pod every 15 s.

**F6. One log line per outage, not per operation** (`OutageLog`).
- **What is logged:** a WARN when it starts, then an INFO when it ends, with its length and the
  number of operations it affected.
- **Where:** the relay's broker and database outages, and the best-effort publishers.
- **Broker outages:** the relay also stops its batch at the first broker failure and pauses 2 s.
  While the broker is down, every other row would fail too.
- **Per-operation detail stays in the metrics.**

**Not done, deliberately.**
- **No generic circuit-breaker library** (Resilience4j). The two breakers here are about 20 lines
  each, tested, and their behaviour is specific (fallback limits; drop and count). A library
  would add configuration surface without removing a finding.
- **No retries on the API's own database calls.** A request that fails with 503 is retried by
  the client with the same Idempotency-Key (ADR-028). Retrying inside the request would hold its
  thread and connection longer, exactly when the database is struggling.

## Consequences

- **Proved by a before/after pair** of chaos runs (ADR-065): `docs/chaos/2026-11-27-resilience.md`.
- **Redis rate-limit decisions** that take longer than 250 ms fall back to per-instance limits
  for 5 s. A long GC pause in the api can trigger that. It is harmless (degraded, never open).
- **Realtime and cache-invalidation publishes are asynchronous.** Tests that observe them await.
- **There are more RabbitMQ queues:** five retry queues per subscription, plus the legacy one
  until it is contracted.
- **A new best-effort Redis publish goes through `BestEffortRedisPublisher`.** A new background
  dependency logs its outages through `OutageLog`.
