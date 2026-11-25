# ADR-037 - Auth limits: sliding windows on the distributed store

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 7.3: apply the distributed rate limiting to `/auth/*` first.

`AuthRateLimitFilter` (ROADMAP 3.4, ADR-023) limited the six public auth
routes per IP with its own `FixedWindowCounter`. That counter had two
problems:
- **It was per process.** With N api instances, each IP got N times the
  limit (ADR-036).
- **It was a fixed window.** A client could spend the whole limit at the end
  of one window and again at the start of the next: 60 login attempts within
  about a second against a limit of 30 per minute. ADR-035 reproduces this
  in a test.

## Decision

- **Same rules, same routes, same key.** The limits per route are unchanged:

  | Route | Limit |
  |---|---|
  | login | 30/min |
  | register | 10/h |
  | password/forgot | 5/15 min |
  | password/reset | 20/15 min |
  | verify-email | 20/15 min |
  | refresh | 60/min |

  - Logout is still not limited.
  - The key is still `getRemoteAddr()`. `X-Forwarded-For` is never read;
    that is tested.
- **A sliding window per route** comes from `RateLimiterFactory`. It runs on
  the configured store: Redis when there is more than one process, with the
  per-instance fallback of ADR-036.
  - The limiter name is the path, e.g. `auth-login`. It is the Redis key
    prefix (`nexus:rl:auth-login:<ip>`) and the metric tag.
- **Why a sliding window here and not a token bucket:**
  - these are caps against abuse (guessing, spam, mail bombing), not traffic
    shaping;
  - a token bucket of capacity 30 would also let 30 through at once;
  - the sliding window enforces "at most about N in any window-long span",
    which is what the rules mean.
- `FixedWindowCounter` is deleted. The in-memory algorithms of ADR-035 cover
  the local store.
- **The per-ACCOUNT login throttle is NOT moved.** It stays in Postgres
  (ADR-023), in the login transaction path. It has to hold exactly, even
  while Redis is down: it is what stops a slow, distributed guess at one
  password, where per-IP limits do not help.
- **IP addresses are personal data.** In Redis they live at most two windows,
  the TTL (at most 2 h, for register), and they are never logged or used as
  metric tags.

## Consequences

- Behind several instances, a client now gets the configured limit, not
  N times it. While Redis is down it gets up to N times the limit, never an
  unlimited budget.
- `Retry-After` comes from the sliding window and is a lower bound (see
  the learning note): a client that retries exactly then may be refused once
  more.
- `AuthRateLimitIntegrationTest` now runs on a Redis Testcontainer and checks
  that the counter is in Redis. `AuthRateLimitFilterTest` pins the rules,
  the key and the 429.
