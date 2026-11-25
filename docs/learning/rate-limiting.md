# Rate limiting: fixed window vs sliding window vs token bucket

Written while building ROADMAP 7.1 (ADR-035). Code:
`apps/api/src/main/java/com/nexus/api/shared/application/ratelimit/`.

## The three, in one sentence each

- **Fixed window:** count requests in `[start, start + window)` and reset at
  the end. Cheapest, but `limit` requests at second 59 plus `limit` more at
  second 60 means 2x the limit in one second.
  `RateLimiterAlgorithmsTest.hasTheBoundaryBurstFlaw` reproduces it: 19
  requests in about 1 s against a limit of 10 per minute.
- **Sliding window (weighted counter):** keep the counts of this window and
  the previous one. The estimate for "the last window" is
  `current + previous * (1 - fraction of the current window elapsed)`. That
  removes the boundary hole, still with O(1) state. The price is that it is an
  approximation, because it assumes the previous window's requests were spread
  evenly.
- **Token bucket:** the bucket holds up to `capacity` tokens and refills at
  `r` per second. A request takes one token. Bursts up to the capacity are
  allowed, and then traffic settles at the steady rate `r`. It is the natural
  model for API traffic.

## What surprised me

1. **The cost of the sweep was in the scan, not the algorithm.**
   - The first version cleaned up idle keys every 1024 calls. A cleanup is
     a full scan of the map, so with 100k keys every call paid about 100
     entry checks.
   - The benchmark showed it: 1.6 M ops/s with keys spread out, against
     7–8 M on one hot key, which is backwards. One hot key should be the
     slow case (contention on a single bin).
   - Sweeping by time (at most once per second) instead brought it to
     23–33 M ops/s.
   - Lesson: amortised cleanup has to be bounded by work done or by time,
     never by "every N calls" when the scan size is not bounded.
2. **What happens when the table is full is a security decision.** Refusing
   new keys (fail-closed) means an attacker with many IPs fills the table and
   everybody is locked out. Allowing new keys (fail-open) means an attacker
   with many IPs is not limited. They were not limited anyway: each IP has its
   own budget. So fail-open costs nothing that a per-IP limiter ever
   protected. Known keys stay limited.
3. **Retry-After for the sliding window is computable, but only as a lower
   bound.**
   - The previous window's weight decays linearly, so the estimate drops below
     the limit at `t = 1 - (limit - 1 - current) / previous`.
   - If the current window alone is full, the earliest answer is the next
     window. In it, though, the old current count becomes the previous count
     and still weighs 100% at first. So the client may have to wait again.
   - The HTTP header is a hint, not a promise, which is acceptable.
4. **"Idle" must mean "indistinguishable from a new key".** Otherwise
   evicting a key resets someone's limit early:
   - for a token bucket, idle means "full again";
   - for the sliding window, "two windows ago or older".

## Numbers (M1 Pro, 8 threads, hand-rolled loop, JIT warmed)

| | hot key | 100k keys | approx. heap per key |
|---|---|---|---|
| fixed window | 8.4 M/s | 33.4 M/s | ~156 B |
| sliding window | 7.6 M/s | 25.4 M/s | ~127 B |
| token bucket | 4.9 M/s | 23.1 M/s | ~136 B |

Caveats:
- This is not JMH. Treat the numbers as relative, from one run on one
  machine.
- The bytes per key are a `Runtime` heap difference over 100k keys, rough to
  ±30%. Most of it is the `ConcurrentHashMap` node and the key `String`, not
  the state record.

The real conclusion is that every option costs well under a microsecond. A
Redis round trip (7.2) costs about **2000x** more (measured below; this note
first guessed 100x before the measurement), so choose the algorithm for its
**semantics**, not its speed.

## Which one where (as built in 7.2/7.3)

- `/auth/*` per IP: a strict cap, where the boundary burst matters to a
  brute-forcer. **Sliding window** (ADR-037, `AuthRateLimitFilter`). The
  per-ACCOUNT login throttle stays in Postgres (ADR-023): it must survive a
  Redis outage exactly, because it is what stops a slow guess at one password.
- The general API per user or tenant: **token bucket**. It is friendly to UI
  bursts (opening a board fires about 10 requests) and enforces the steady
  rate.
- Daily quotas: **fixed window**. The boundary burst is irrelevant at
  that scale. None exist yet, so the fixed window is not wired to anything.

## Run the benchmark

```bash
cd apps/api && ./mvnw test -Dtest=RateLimiterBenchmark -Dnexus.benchmark=true -Dgroups='!integration'
```

## Distributed (7.2, ADR-036): Redis + Lua

What I measured (`RedisRateLimiterBenchmark`, opt-in): Redis 7 in Docker
Desktop on the same M1 Pro, one Lettuce connection.

| | p50 | p99 | 16 threads |
|---|---|---|---|
| token bucket script | 228 µs | 556 µs | ~29k decisions/s |
| sliding window script | 215 µs | 335 µs | ~32k decisions/s |

- Docker Desktop on macOS routes through a VM. Same-host Linux, or a Redis in
  the same zone, is usually faster, so read these as upper bounds.
- 220 µs against ~0.1 µs in memory: the network hop *is* the cost. The script
  itself is a handful of hash operations.
- 30k decisions/s from one instance is far above what one api instance serves.
  If it ever were not enough, a local pre-check can absorb most calls (grant
  locally while the shared budget is far from empty).

### What was not obvious

1. **The TTL refills the bucket.**
   - The key expires when the bucket would be full again, so "no key" and
     "full bucket" mean the same thing.
   - A mutant that removed refilling entirely passed my first refill test,
     which slept past the TTL: the key expired and came back full.
   - The test now checks a *partial* refill while the key still exists.
   - The `min(capacity, ...)` cap cannot be observed at all: by the time it
     would apply, the key is gone. It stays as a guard; the mutation report
     marks it as an equivalent mutant.
2. **Fixing one bug can hide another test's purpose.**
   - Making a 429 transient for `Idempotency-Key` (it was stored for replay:
     see ADR-036) also made "per-user limit runs before idempotency"
     unobservable in the database. Moving the filter after idempotency still
     left no rows behind.
   - The real property is "a refused request costs the database nothing", so
     the test now counts pool borrows (`hikaricp.connections.usage`).
3. **Where you count is a security decision, again.**
   - Per-tenant budgets keyed on the organization *in the path* let any account
     exhaust any tenant with requests that only ever get 404.
   - Counting where access is *granted* closes that.
4. **Redis down is neither open nor closed.**
   - Falling back to per-instance limits keeps the limit, only N times looser.
   - The circuit breaker makes a hung Redis cost one timeout per 5 s, not one
     per request.

## Run the Redis benchmark

```bash
cd apps/api && ./mvnw test -Dtest=RedisRateLimiterBenchmark -Dnexus.benchmark=true
```
