# ADR-064 - Tuning from the load findings: fix the hot spots, keep the defaults that measured best

**Status:** Accepted
**Date:** 2026-11-27

## Context

The 13.1 baseline (ADR-063, `docs/performance/2026-11-27-baseline.md`) measured one api pod at
its Kubernetes limits (2 CPU, 1 GiB):
- **About 1,000 VUs at about 1,000 RPS.** The pod was CPU-bound, with 7.6-7.8 SQL statements
  and 0.21 ms of database time per request, and no N+1.
- **Past the knee, throughput collapsed.** Two runs at 5,000 VUs gave 799 and 397 RPS.

A Java Flight Recorder run (separate from the measured runs) explained where the CPU went:
1. **The rate limiter's Lua script was re-read on every request.** A `RedisScript` built from a
   `ClassPathResource` checks `lastModified` on each execution. Inside the jar that check THROWS
   a `FileNotFoundException`, so one exception was built per request.
2. **A thread per Pub/Sub message.** `RedisMessageListenerContainer` defaults to a
   `SimpleAsyncTaskExecutor`. One run created 87,675 `realtimeFanout-N` threads.
3. **Serial GC** (the JVM's choice for 2 CPU / 1 GiB) paused 6.8 s in 120 s at 1,000 VUs.
4. **JDBC observation took about 21 % of the CPU.** `datasource-micrometer` observed every
   Connection, PreparedStatement and ResultSet, each behind a Spring AOP proxy.
5. **Hibernate 7 logs JDBC errors under `org.hibernate.orm.jdbc.error`.** The
   `SqlExceptionHelper: OFF` setting no longer silenced them, so every expected duplicate (a
   409) logged the driver's detail, `Key (email)=(...)`. **That put an e-mail in the logs**, a
   security issue the load test found.

## Decision

Each change below was measured on the same lab, at 1,000 and 5,000 VUs. Each kept change was run
twice. The rejected ones are recorded too, so nobody re-tries them without new evidence.

**Kept: code.**
- **Scripts are TEXT.** A `RedisScript` is built from a string read once at class load
  (`StaticScriptSource`), never from a `Resource`. `RedisRateLimiterScriptTest` pins it.
- **Every Pub/Sub listener container gets a bounded executor**
  (`PubSubListenerExecutors.bounded`):
  - one thread, so publish order is kept;
  - a queue of 10,000;
  - when the queue is full, the message is DROPPED, counted in `nexus.pubsub.dropped{listener}`
    and logged at most once a minute. Both channels are best effort (ADR-032, ADR-033).
  - It never blocks Redis' event loop and never creates a thread per message.

  `MultiInstanceRealtimeIntegrationTest` checks that each container uses its executor bean.
- **Both Hibernate JDBC error loggers are OFF.** Unexpected SQL errors are still logged as a 500
  by `GlobalExceptionHandler`. `UniqueConstraintTranslationIntegrationTest` captures the output
  of a duplicate registration: no address, no JDBC error line.

With the code changes alone, 5,000 VUs gave 854 and 827 RPS: no collapse.

**Kept: `jdbc.includes: QUERY`.**
- **Only queries are observed.** The query spans (inside the request's trace, ADR-045) and the
  `jdbc.query` timer stay. Nothing read the Connection and ResultSet observations: the database
  dashboard's acquire p95 is Hikari's own `hikaricp.connections.acquire`.
- **Measured:** 5,000 VUs went from 854 / 827 to 1,091 / 1,189 RPS. CPU per request at
  1,000 VUs went from 1.2-1.3 ms to 1.0-1.2 ms.
- **Pinned by `RequestContextObservabilityIntegrationTest`:** the query timer exists, and no
  `jdbc.connection` or `jdbc.result-set` meter or span does.

**Rejected, with the measurement.**

| Change | Result | Verdict |
|---|---|---|
| G1 GC (`-XX:+UseG1GC`) | 945 RPS on code fixes alone. On top of `QUERY`: 1,172 / 1,089, against 1,084 / 1,279 without it. More memory: 940-958 MiB at 5,000 VUs. | Inside the noise, and it costs heap. Serial stays (the JVM's own choice at these limits). |
| Parallel GC | 876 RPS, 64 5xx, p99 14.9 s at 5,000 VUs | Worse |
| JDK proxies (`jdbc.datasource-proxy.type=PROXY`) | 1,084 / 1,279 against 1,091 / 1,189 | Inside the noise. The default stays. |
| Virtual threads (`spring.threads.virtual.enabled`) | Equal at 1,000 VUs. At 5,000 VUs: 638 / 609 RPS, **84-86 % failed**, about 70,000 Hikari timeouts per run, memory at the 1 GiB limit. | Rejected. See below. |

**Why virtual threads failed.**
- Tomcat's 200 platform threads are, in effect, the pod's concurrency limit (a bulkhead): at
  most 200 requests compete for 10 connections, and the rest wait in the accept queue
  holding nothing.
- With virtual threads, every accepted connection becomes a running request. Thousands wait on
  the pool, time out after 3 s and answer 503, and each one holds memory while it waits.
- **Virtual threads stay off until a concurrency limit sits in front of the pool**, for example
  a semaphore or a bulkhead (13.4). Then this ADR is revisited with a new pair of runs.

**Not changed, because the data does not ask for it.**
- **Hikari pool (10).** Active connections averaged about 1, at most 5, even at 5,000 VUs. The
  database spent about 0.2 ms per request. A larger pool would only move the queue.
- **Indexes and N+1.** `pg_stat_statements` showed no slow statement and a flat
  statements-per-request count.
- **Caching.** The hottest statement is the active-user check (one per request, 0.015 ms). The
  database is not the bottleneck; the api's CPU is.

## Consequences

- **One pod's capacity at 5,000 VUs went from 799 / 397 RPS to the numbers in
  `docs/performance/2026-11-27-tuning.md`.** It no longer collapses.
- **Connection-level and ResultSet-level JDBC observations are gone.** A diagnosis needing them
  turns them back on with `JDBC_INCLUDES` for that run.
- **Past the knee, latency still grows without bound.** At 5,000 VUs, p50 is several seconds.
  There is no admission control or load shedding yet; that is 13.4 (bulkheads, timeouts).
- **The GC choice belongs to these limits.** If the pod gets 2 GiB or more, the JVM picks G1
  by itself. That change needs a new pair of runs.
- **A new Pub/Sub listener container MUST set a bounded executor.**
