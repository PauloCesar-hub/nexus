# 02 - Redis

## 1. Redis was optional, but it still froze the API

**What happened.** Nexus can work without Redis. In the chaos lab, stopping or hanging Redis still
left the API without responses **for 3 to 4 seconds**. With Redis hung, up to 1,940 events were
left waiting for delivery.

**Why.**
- **The timeout was too long.** Rate limits used the shared 2 s timeout, sometimes twice per
  request. The breaker only opened after the first timeout.
- **Requests held a database connection while they waited.** The tenant limit is checked inside a
  transaction. The only alert that reacted was for the **database pool**, which pointed to the
  wrong component.
- **Optional work delayed required work.** The thread that delivered events also sent realtime
  messages.

**The fix** uses a separate 250 ms connection for limits. Realtime messages and cache updates go
through a separate thread with a queue limit and a breaker. Afterwards:

| Redis hung | Before | After (run 1 / run 2) |
|---|---|---|
| p99 | 2,008 ms | 254 / 254 ms |
| Most events waiting | 1,940 | 14 / 11 |

**The rule.** A dependency is only optional if requests do not wait long for it. Give each kind of
call its own timeout, and keep optional work off the threads that required work needs.

**Source:** [chaos report](../chaos/2026-11-27-chaos.md),
[before and after](../chaos/2026-11-27-resilience.md),
[ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) and the
[post-mortem](../incidents/2026-11-27-redis-hung.md).

## 2. When Redis is down, "allow everything" and "block everything" are both wrong

If limits disappear when Redis fails, an attacker benefits from taking it down. If every request is
refused, an optional dependency takes down the API.

**The rule.** Fall back to limits on each instance. **The cost:** N instances allow up to N times
the limit. We accept that and document it.

**Source:** [ADR-036](../adr/ADR-036-distributed-rate-limits.md) and `FallbackRateLimiterTest`.

## 3. One exception per request was too small to notice

**What happened.** Load tests showed that the rate limiter's Lua scripts were read from inside the
jar in a way that **threw and caught an exception on every execution**. The results were
correct, so functional tests could not catch it.

**The rule.** Read the script once as text, and reuse it. `RedisRateLimiterScriptTest` checks this.
**Correct results do not mean the code is efficient: profile it under load.**

**Source:** [ADR-064](../adr/ADR-064-tuning-from-load-findings.md).

## 4. The default Pub/Sub listener created a thread for every message

**The rule.** Each listener now uses one thread and a queue of 10,000 messages. One thread keeps
messages in order. If the queue fills up, messages are dropped **and counted**. That is acceptable
only because these messages are optional and the database has the real data.

**Source:** [ADR-064](../adr/ADR-064-tuning-from-load-findings.md) and
`MultiInstanceRealtimeIntegrationTest`.

## 5. Deleting a cache entry is not enough

**The problem.** Request A misses the cache and reads the **old** value from the database. Request
B changes the value and clears the cache. A then puts the old value back in the cache, and it
stays there until it expires.

**The rule.** Each key has a generation number. A read that started before the entry was cleared
may not save its value. Removing this check made a test fail.

**Two things are deliberately not trusted to the cache:**
- **Permission checks for writes** always use the database. If a cache update is lost, a read may
  be briefly out of date, but a write never uses old permissions.
- **Project memberships are never cached.** When someone leaves an organization, the database
  deletes them automatically. A cached copy could bring back access after they rejoined.

**Source:** [ADR-033](../adr/ADR-033-cache-aside.md),
[ADR-034](../adr/ADR-034-authorization-cache.md),
`CacheAsideTest#aLoadThatRacedAnInvalidationDoesNotWriteItsStaleValueBack` and
`AuthorizationCacheIntegrationTest#ifAnInvalidationIsLostReadsMayLagButWritesNeverDo`.

## 6. A sliding window can let one extra request through

**What happened.** A browser test expected login to be blocked by attempt 31. In CI, it was blocked
at attempt **32**. Our first guess was that the new 250 ms timeout had made the limiter fall back.
That did not fit: a fallback would have let through about seven extra attempts, not one.

**Why.** The limiter assumes that requests in the previous minute were spread out evenly. Here they
all came near the **end** of it, so they were undercounted. A simulation of the Lua formula gave
the same result, 32, when the attempts crossed into a new minute.

**The rule.** The limiter was working as designed, so we fixed the **test**: it now starts just
after a new minute. Before blaming the latest change, check whether it would cause the **exact**
result you see.

**Source:** [rate limiting](rate-limiting.md),
[ADR-035](../adr/ADR-035-rate-limiting-algorithms.md) and step 8 of `apps/web/e2e/smoke.mjs`.

## Your turn

1. Why does a 250 ms timeout help if the breaker already stops calls to Redis?
2. Draw lesson 5 as a timeline with two threads. Where does the generation check stop the old value?
3. Simulate 30 requests at second 55 of a minute, followed by one every second. When is the first
   one allowed again?
