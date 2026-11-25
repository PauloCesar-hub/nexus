# ADR-035 - Rate limiting algorithms: three in memory, one contract

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 7.1: implement fixed window, sliding window and token bucket in memory,
test them and compare them, before the distributed limiter (7.2) and its use on
`/auth/*` (7.3). One limiter already exists: the per-IP `FixedWindowCounter`
behind `AuthRateLimitFilter` (3.4). It stays as it is until 7.3 replaces it.

## Decision

### One contract
`shared.application.ratelimit.RateLimiter`:
`tryAcquire(key) -> RateLimitDecision(allowed, remaining, retryAfter)`.
- `retryAfter` exists so that 7.2 can send `Retry-After` on a 429. It is
  always positive on a refusal.
- The key is opaque, e.g. `ip:1.2.3.4`, `user:<uuid>` or `org:<uuid>`. Its
  scope is the caller's choice.

### Three implementations, all O(1) state per key

| | Fixed window | Sliding window (weighted counter) | Token bucket |
|---|---|---|---|
| State | start, count | window index, current, previous | tokens, last refill |
| Burst at the window boundary | **up to 2x the limit** (tested) | no | up to capacity, by design |
| Exactness | exact per window | approximation (assumes the previous window was even) | exact |
| Best for | cheap coarse quotas ("1000/day") | "N per window" without the boundary hole | "N/s with some slack" (API traffic) |

The exact sliding window (a timestamp log per key) costs O(limit) memory per
key. It was rejected for an in-memory limiter keyed by IP, because the memory
it uses would then be under the client's control.

### Shared mechanics (`KeyedState`)
- **Atomic per key:** `ConcurrentHashMap.compute` locks one bin, never the
  whole map. A test with 16 threads and 200 calls gets exactly the limit.
- **Bounded memory:** at most `maxKeys` keys.
  - Idle keys are swept at most once per second, and again when the table is
    full.
  - A key is idle when its state equals a fresh key's: the window has
    expired, two windows have passed, or the bucket is full again. Dropping it
    therefore changes no decision.
- **A full table fails OPEN for NEW keys.** Known keys stay limited.
  Refusing instead would let anyone with enough distinct keys (IPs) lock out
  everyone else. That is a worse outcome than briefly not limiting the newest
  key.

### Measured (not quoted as absolute numbers)
- The setup: a hand-rolled benchmark (`RateLimiterBenchmark`, opt-in with
  `-Dnexus.benchmark=true`, never in CI), run on an M1 Pro with 8 threads.
- All three handle tens of millions of decisions per second with 100k keys,
  and 5–8 M/s on one contended key. In practice the cost of a limiter is the
  network hop to Redis (7.2), not the algorithm.
- Token bucket is the slowest of the three. Its idle check does arithmetic in
  `double`, and the Instant math costs more.
- The benchmark caught a design bug:
  - The bug: the first version swept every 1024 CALLS. A sweep is a full scan,
    so every call paid O(keys/1024) and throughput with 100k keys was
    1.6 M/s.
  - The fix: sweep by TIME instead, at most once per second, which gives
    23–33 M/s.
- See `docs/learning/rate-limiting.md`.

## Consequences
- 7.2 implements the same `RateLimiter` contract on Redis, with a Lua script
  for atomicity. The in-memory versions remain for unit tests and for a
  single-instance fallback.
- The in-memory limiters are per process. With N replicas the effective limit
  is N times the configured one. That is why 7.2 exists (ADR-032 has the same
  constraint for realtime).
- The clock is injected. Tests use a mutable clock, never sleeps.
