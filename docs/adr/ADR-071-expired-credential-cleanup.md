# ADR-071 - Expired credentials are deleted only when they can no longer change an answer

**Status:** Accepted
**Date:** 2026-11-30

## Context

`refresh_tokens` (ADR-020) and `login_throttles` (ADR-023) were never purged (threat model R10). They
keep growing, and they keep data for longer than needed. `login_throttles` holds e-mail addresses
as typed, which may belong to people without an account.

**Both tables are security state, so deleting a row too early weakens a control:**
- an expired refresh token that was already rotated is still evidence. Presenting it reveals a theft
  and revokes the whole session. Without its row, it looks like any unknown token, and the stolen
  session lives on;
- without its throttle row, a blocked e-mail gets a new set of password guesses.

## Decision

| Rows | Deleted | Why it is safe |
|---|---|---|
| `refresh_tokens` | 1 day after `family_expires_at`, **never based on `expires_at`**, and revoked tokens no earlier | After the session (family) ends, `rotate` returns the same 401 for every token in it, before any reuse check |
| `login_throttles` | 1 day after the throttle window ends (it reads the same property as `LoginThrottle`) | The next attempt starts a new window anyway |

- **The one-day margin is a constant.** It covers a difference between the API's clock and the
  database's. No setting can shorten it.
- **Bounded and short.** Scheduled jobs share one thread with the outbox relay, so one run deletes
  at most 10 batches of 1,000 rows per table. It runs every hour, oldest rows first, and the next
  run continues. Each batch is its own transaction.
- **It never waits for a row.** `FOR UPDATE SKIP LOCKED` skips a row in use, so logins and refreshes
  do not wait behind another lock, and several workers can run it at once. A row that changed in the
  meantime is checked again before it is deleted.
- **Finding and deleting both use an index.** V35 adds `idx_refresh_tokens_family_expiry`
  (`CONCURRENTLY`), and V15 already had one for throttles. The first version joined the rows to
  delete with the table, and read the WHOLE table for every batch. Now `ARRAY(...)` picks the keys
  once and the rows are deleted by primary key.
- **Only workers run it** (ADR-030). `nexus.security.credential-cleanup.enabled=false` turns it off,
  and `.interval` changes how often it runs (default `1h`).
- **Only counts are logged and measured:** `nexus.security.credentials.purged{kind}`, where `kind`
  is `refresh_token` or `login_throttle`. Never an e-mail, a hash or an id.
- **A database outage is logged once, and the next run tries again** (ADR-066). Any other error is
  not hidden.

**The cleanup is not audited:** it is system maintenance and changes nobody's access.

## Consequences
- **Deletion is permanent.** Only a database backup can bring the rows back.
- **After a logout, or a revocation, tokens stay** until a day after the session's original end: at
  most about 31 days after login (`FAMILY_LIFETIME` is 30 days).
- **Logging out with a token of a deleted session** is a silent 204, as for any unknown token. If
  the session was never revoked, that logout used to be audited. The session had already ended.
- **A throttle row can stay for about a day** after its window ends, or longer if there is a backlog.
- **A large backlog takes time:** at most 240,000 rows a day per table for each worker. A long
  attack that uses many addresses could add rows faster than that. Watch the metric and the tables'
  size. No alert watches the cleanup.
- **PostgreSQL reuses the freed space** but does not normally return it to the disk.
- **Account link tokens (`user_tokens`) are still never purged.** They were not part of R10, and
  have their own rules (ADR-019, and the mail cooldown reads them). R10 now covers only them.

## Verification
- `ExpiredCredentialCleanupIntegrationTest` (11 tests, real endpoints and PostgreSQL):
  - theft is still detected with an expired, rotated token of a live session, after a cleanup;
  - revoked tokens of a live session stay;
  - the margin, just inside and just outside it. A whole session goes, and no other is touched;
  - refresh and logout give the same answers before and after a deletion;
  - a blocked account stays blocked, and a longer configured window keeps rows longer;
  - a row in use is skipped without waiting, and a changed row is kept;
  - each run is limited, and it runs only on an enabled worker;
  - EXPLAIN shows an index for finding AND deleting, over 40,000 rows per table, with nothing
    disabled in the planner.
- `ExpiredCredentialCleanupTest` (2 unit tests): an unavailable database, and an unexpected error.
- **Mutation testing: 8 of 8 caught.** The mutants used the token's expiry instead of the session's
  end, had no margin, ignored the throttle window, deleted throttles during a block, waited for rows
  in use, ran on api-only instances, had no limit per run, or deleted revoked tokens at once. The
  one that waits for rows first HUNG the build: `@Timeout` cannot interrupt a wait for a database
  lock. That test now runs the cleanup in another thread, so it fails after 10 s.

**Not tested:** two workers cleaning at the same time, the hourly timer itself, and a large backlog
in production-like conditions.
