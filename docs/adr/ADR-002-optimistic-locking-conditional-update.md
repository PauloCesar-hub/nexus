# ADR-002 - Optimistic locking via version-conditioned UPDATE

**Status:** Accepted
**Date:** 2026-11-23

## Context

Project brief section 11: two users read an issue at version 5; the first
writer moves it to 6; the second must get a conflict, not silently win.

`issues.version` and JPA's `@Version` exist since `V1__init.sql`. But
`@Version` on a load-modify-save only protects inside one persistence
context. Across two HTTP requests, each request loads the CURRENT row and
saves relative to that, so a client holding a stale version is never
compared against anything.

## Decision

The client echoes the version it last read (`expectedVersion`). The
repository issues one statement:

```sql
UPDATE issues SET status = ?, updated_at = ?, version = version + 1
WHERE id = ? AND version = ?   -- the CALLER's version
```

Zero rows affected means a stale read, reported as `409 version_conflict`
with the row's real `currentVersion` so the client can re-read and retry.

## Consequences

- The conflict check is atomic in the database - no read-then-write window.
- Bulk UPDATE bypasses the first-level cache. The tenant check loads the
  `Issue` earlier in the same transaction, so `@Modifying` uses
  `clearAutomatically` (and `flushAutomatically`); otherwise the refetch
  after a failed update returns the stale copy and the 409 would report the
  wrong `currentVersion`.
- Only status changes use this path so far. Other mutations (title,
  assignee, ...) must follow the same pattern when added, or they
  reintroduce the lost-update bug.
- Covered by `IssueControllerIntegrationTest` against real PostgreSQL.
  Note it simulates the race sequentially (second request carries a stale
  version); a true multi-threaded race test is still to be written.

## Alternatives considered

- Entity-managed `@Version` only: rejected, see Context.
- Pessimistic locking (`SELECT ... FOR UPDATE`): holds locks across a user's
  think time or forces short transactions that don't help the stale-read case.

## Verification under real concurrency (added 2026-11-23, ROADMAP 1.10)

`IssueStatusConcurrencyIntegrationTest`: 10 HTTP clients holding the same
version PATCH the status at the same instant (CyclicBarrier, real Tomcat,
real Postgres), repeated 20 rounds: always exactly one 200 and nine 409s, each
409 carrying the winner's `currentVersion`, and the stored row equal to the
winner's write.

Why it holds: under READ COMMITTED a second `UPDATE ... WHERE version = ?`
blocks on the row lock, then re-evaluates its WHERE against the committed
row (version already bumped) and matches zero rows.

Mutation test: replacing `AND i.version = :expectedVersion` with a tautology
made all 10 writers "win" (silent lost updates) and the test failed in every
round - so the test does exercise the race, not just sequential calls.

## Guard for future mutations (added 2026-11-23, ROADMAP 1.12)

Title/description/assignee/priority edits do not exist yet (Phase 2). To keep
them on this pattern, `architecture.OptimisticLockingArchitectureTest` fails
the build if:

- `Issue` gains a public instance method that writes a field (the
  load-modify-save shape that `@Version` cannot protect across requests);
- any `@Modifying` query in `IssueJpaRepository` does not both check
  `version = :expectedVersion` and increment `version = version + 1`.

`OptimisticLockingRulesSelfTest` proves both rules fire on wrong fixtures; a
temporary `Issue.rename()` made the production check fail as expected.
If a future design deliberately needs mutators (e.g. a different locking
strategy), change this ADR first, then the rule.
