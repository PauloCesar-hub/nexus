# Exercise: Redis stopped answering

**A chaos lab exercise, not a production incident.**

| | |
|---|---|
| **Date** | 2026-11-27 |
| **Experiments** | `redis-kill` (Redis stopped) and `redis-blackhole` (Redis hung, connections still open) |
| **Fault length** | 60 s |
| **Findings** | F1 and F2 |
| **Data lost** | None: every acknowledged write was in the database |
| **Source** | [Before](../chaos/2026-11-27-chaos.md), [after](../chaos/2026-11-27-resilience.md). Unless stated otherwise, "before" is run 2 |

## Summary

Redis only supports limits, caches and realtime messages. When it stopped answering, it still
**froze the API for about 4 s**. Event delivery also fell behind, with up to 1,940 events waiting.

## Impact

- **Requests:** none failed, but for 3 to 4 s nobody got a response. The p99 was about 2 s.
- **Events:** the backlog peaked at 1,089 with Redis stopped and 1,940 with it hung. When hung, it
  took 65 s after Redis returned to clear. Notifications and automations ran up to about 2 minutes
  late.

## Timeline (seconds from the start of the fault)

| Time | What happened |
|---|---|
| 0 | Redis stops answering |
| 0 to about 4 | No API responses, until the rate limiters' breakers open |
| about 11 to 13 | `NexusConnectionPoolSaturated` goes pending |
| until 60 | Limits apply per instance. About 1 % of requests take 2 s. Event delivery is slow |
| 60 | Redis returns. The API responds normally within 1 s |
| about 125 | The backlog from the hung Redis is back to normal |

## Detection

No alert named Redis. The database pool alert went pending, which **pointed at the wrong
component**. The fault was too short for it to fire. The logs named Redis, but nothing pointed to
them.

## Root cause

- **Shared timeout:** the rate limiters used the shared 2 s Redis timeout, once for the user limit
  and once for the tenant limit. The breaker only opened after the first timeout.
- **Waiting while holding a database connection:** the tenant limit waits inside a database
  transaction.
- **Optional work delaying required work:** realtime messages were sent by the same thread that
  delivered events, so each one could block delivery for 2 s.

**Underneath all three:** an optional dependency sat on a required path, with a timeout chosen
for other uses.

## What went well

- **The fallback worked:** rate limits never switched off. They applied per instance (ADR-036).
- **No events were lost:** the outbox kept them.
- **A hung Redis was tested as well as a stopped one.** Its backlog was almost twice as large and
  took over five times longer to clear.

## Actions

| Action | Status |
|---|---|
| Rate limiters use their own Redis connection: 250 ms timeout, and commands rejected while disconnected | **Done** (ADR-066). p99, after run 1 / run 2: **96 / 8 ms** stopped, **254 / 254 ms** hung |
| Best-effort messages use their own thread, a bounded queue and a breaker. Dropped messages are counted | **Done** (ADR-066). Backlog peak, after run 1 / run 2: **15 / 13** stopped, **14 / 11** hung |
| Move the tenant limit out of the database transaction | **Not planned.** The wait is at most 250 ms until the breaker opens. Moving it would split the access check from the charge (ADR-066) |

**Detection is unchanged:** with the fix, neither Redis experiment made any alert go pending, and
no alert covers Redis itself. Redis going down reduces service but does not stop it.
`NexusTargetDown` with `job="redis"` covers only its exporter.
