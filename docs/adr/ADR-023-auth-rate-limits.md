# ADR-023 - Login throttling, per-IP auth limits and mail cooldown

**Status:** Accepted. The per-IP limiter (in-memory fixed window) was replaced by a
distributed sliding window in ADR-037; the rules and the per-account throttle are unchanged.
**Date:** 2026-11-24

## Context

ROADMAP 3.4: rate-limit login and registration, and define a lockout policy.
Until now nothing stopped:
- online password guessing against one account;
- credential stuffing across many accounts;
- sign-up spam;
- mail bombing a victim through `/auth/password/forgot`.

The general distributed limiter (Redis, algorithms compared) is ROADMAP
Phase 7. Redis is not a dependency yet (ADR-006).

## Decision

### 1. Per-account login throttle (Postgres, shared by every instance)
- **At most 5 attempts per 15-minute window per e-mail** (fixed window,
  `nexus.security.login-throttle.*`).
- The 6th attempt and every later one in the window get **429
  `too_many_attempts`** with `Retry-After`, **even with the right password**.
  Otherwise the lock means nothing.
- **Keyed by the normalized e-mail as typed** (trimmed, lower case
  `Locale.ROOT`), **whether or not an account exists**. Unknown addresses are
  throttled identically, with a byte-identical body, so a 429 never reveals
  which addresses are registered.
- **Counted before the password is checked**, with ONE atomic statement
  (`INSERT ... ON CONFLICT DO UPDATE ... RETURNING`). A parallel burst of 20
  guesses gets **exactly 5** password comparisons, not 20.
- A blocked attempt costs no lookup and no BCrypt, so it is also cheaper to
  serve.
- A successful login clears the count. A **password reset clears it too**: the
  owner proved control of the inbox, and that is how a locked-out user gets
  back in.
- **Transactions.** The count must survive the rollback of a failed login, so
  it commits on its own, **before** the login transaction opens
  (`ThrottledLogin`, which is not transactional, then `LoginService`).
  - A first version called it with `REQUIRES_NEW` from inside the login
    transaction. Every request then held two pool connections, and the
    20-request burst test **deadlocked the 10-connection pool** (30-second
    timeouts).
  - `LoginThrottle.acquire` is now `Propagation.NEVER`, so nesting it again
    fails immediately instead of under load.

### 2. Per-IP limits on the public auth routes (in memory, per instance)
`AuthRateLimitFilter` answers **429 `rate_limited`** with `Retry-After`. The
fixed windows per client IP and route are:

| Route | Limit |
|---|---|
| `POST /auth/login` | 30 / min (bounds credential stuffing across accounts) |
| `POST /auth/register` | 10 / hour |
| `POST /auth/password/forgot` | 5 / 15 min |
| `POST /auth/password/reset`, `POST /auth/verify-email` | 20 / 15 min |
| `POST /auth/refresh` | 60 / min |
| `POST /auth/logout` | not limited: it only ever revokes |

- The client is `request.getRemoteAddr()`. Behind a proxy, set
  `server.forward-headers-strategy` so that Tomcat trusts only known proxies.
  `X-Forwarded-For` is never parsed by hand, because clients can forge it.
- **Memory is bounded.** There are at most 100k live keys, and expired windows
  are evicted. When the table is full of live keys, a new key is let through
  (**fail-open**, logged). Failing closed would let an attacker with many
  addresses lock everyone else out, and the per-account throttle still
  protects the accounts.
- Per instance only. With N instances the effective limit is N times higher.
  Phase 7.2 (Redis) replaces this.

### 3. Mail cooldown
`/auth/password/forgot` and `/me/verify-email/resend` send **at most one mail
per purpose and user per 60 seconds**. The answer is still 202, so a victim's
inbox cannot be flooded through us.

## Consequences and accepted trade-offs
- **Targeted lockout (DoS of one account).** Anyone who knows an e-mail can
  keep that account locked by sending 6 wrong passwords every 15 minutes. Three
  things limit this:
  - the per-IP limit;
  - the lock is temporary and never escalates, so an attacker cannot extend it
    to days;
  - a password reset unlocks the account.

  Escalating locks (1, 2, 4... hours) were rejected for exactly this reason.
- **The throttle table grows.** It grows with distinct submitted e-mails and
  is bounded per IP. Rows are deleted one day after their window ends (ADR-071,
  2026-11-30), using the index on `window_started_at`.
- **Test configuration.** Integration tests run from 127.0.0.1 and log in
  constantly, so `src/test/resources/application.properties` relaxes both
  limits. `LoginThrottleIntegrationTest` and `AuthRateLimitIntegrationTest`
  switch the production values back on with `@DynamicPropertySource`. A
  `@DynamicPropertySource` in the shared base class could NOT be overridden
  by a subclass; the tests caught that.

## Verification
- `LoginThrottleIntegrationTest` (7 tests) covers:
  - 5 failures, then 429 even with the right password, with `Retry-After`;
  - unknown e-mails throttled with an identical body;
  - success resets the count;
  - case and whitespace are ignored in the key;
  - the lock ends with the window;
  - a password reset unlocks;
  - a 20-request parallel burst gives exactly five 401s and fifteen 429s.
- `AuthRateLimitIntegrationTest` (4 tests) covers:
  - login is limited per IP across 30 different accounts;
  - forgot allows 5 per 15 minutes;
  - register allows 10 per hour;
  - logout is never limited.
- `AccountLifecycleIntegrationTest`: repeated forgot and resend requests send
  one mail.
- `FixedWindowCounterTest` covers the window, key independence, eviction and
  fail-open when full.
- Mutation testing killed 8 of 8 mutants:
  - no throttle;
  - success does not clear;
  - reset does not unlock;
  - the key is not normalized;
  - an off-by-one limit;
  - the IP filter is off;
  - no forgot cooldown;
  - no resend cooldown.
