# 01 - PostgreSQL

## 1. A check in Java does not stop a race

**What happened.** We removed one protection at a time and ran real concurrent requests:

| Protection removed | Result |
|---|---|
| The version check in the issue `UPDATE` | All 10 writers "won", in every round: edits were lost with no error |
| The organization row lock while counting owners | Two owners demoted each other. Both got a 200, and **no owner was left**, in all 10 rounds |
| The issue counter, replaced with `max + 1` | All 5 rounds failed. The unique constraint stopped the duplicates, but users got a 500 |

**Why.** Each request checks the data, decides, then writes. Another request can change the data
between those steps. A normal transaction does not prevent this at PostgreSQL's default isolation
level, READ COMMITTED.

**The rule.** Choose the protection that fits the rule:
- **One row:** put the condition in the `UPDATE` itself (`WHERE version = ?`).
- **Several rows:** lock their parent row, then check **again** under the lock.
- **A sequence:** use `UPDATE ... RETURNING` in the same transaction as the insert.
- **Uniqueness:** use a unique constraint. An earlier check only gives a clearer error.

**Source:** [ADR-002](../adr/ADR-002-optimistic-locking-conditional-update.md),
[ADR-013](../adr/ADR-013-organization-rbac.md), [ADR-018](../adr/ADR-018-issue-keys.md),
`IssueStatusConcurrencyIntegrationTest` and `OwnerInvariantConcurrencyIntegrationTest`.

## 2. A bulk update can leave Hibernate with old data

**The problem.** The access check loads an issue. A bulk `UPDATE` then changes the row directly in
the database, so Hibernate does not update the copy it already loaded. If the update finds a
conflict, reading the issue again can return **that old copy**. The 409 would then report the
wrong current version.

**The rule.** Bulk updates use `clearAutomatically` and `flushAutomatically`. Issues are never
changed with `setX()` and `save()`. Architecture tests check that issues have no methods that
change them this way, and that their bulk updates check and increase the version.

**Source:** [ADR-002](../adr/ADR-002-optimistic-locking-conditional-update.md) and
`OptimisticLockingArchitectureTest`.

## 3. `REQUIRES_NEW` can use up the connection pool

**What happened.** The first login throttle saved its count with `REQUIRES_NEW` from **inside** the
login transaction. A test with 20 simultaneous requests **deadlocked the 10-connection pool**,
with 30-second timeouts.

**Why.** Each request held one connection while waiting for another. Once 10 requests each held
one, none were left, and nobody could continue.

**The rule.** Save the independent part first, then open the main transaction. The throttle now
uses `Propagation.NEVER`, so nesting it fails at once, not only under load.

**Source:** [ADR-023](../adr/ADR-023-auth-rate-limits.md) and
`LoginThrottleIntegrationTest#aParallelBurstGetsAtMostFivePasswordChecks`.

## 4. Settings stay on pooled connections

We ran into this **twice**:
- **Migration timeout:** with `SET` followed by `RESET`, Flyway ran the reset on a **different**
  connection. A pooled connection kept the 1 s `lock_timeout`. `SET LOCAL` did not help either: it
  ran outside the migration's transaction, so it had no effect.
- **Test schema:** two test classes ran `SET search_path` on a pooled connection. **The problem
  stayed hidden until V31 needed a change to Flyway's lock.** With that change, a migration could
  not find the `vector` type in `public`, and later tests could not find `users`.

**The rule.** Never change session settings on a pooled connection. Use a separate connection and
close it afterwards.

**Source:** [ADR-060](../adr/ADR-060-zero-downtime-migrations.md) and `support.TestFlyway`.

## 5. `CREATE INDEX CONCURRENTLY` waits for transactions, including Flyway's

**What happened.** V31 was the first migration to create an index concurrently, and **the test run
hung for more than 20 minutes**. The database showed why: the index was waiting for a transaction
that Flyway had left open for its own lock, while Flyway was waiting for the index. The
application already used the safe setting. Two test classes ran Flyway without it.

Then we tested what happens if the index fails halfway. **Our documented recovery did not work.**
Dropping the invalid index is not enough, because Flyway still has a record of the failure and
will not continue until that is removed too.

**The rule.** Code that runs migrations must use the application's settings. Test a recovery
procedure before you need it.

**Source:** [migrations.md](../operations/migrations.md#when-create-index-concurrently-fails) and
the [ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) amendment.

## 6. Small tables cannot show whether an index helps

With few rows, reading the whole table can be the fastest option. The query plan then says nothing
about a large table. **We check plans with a realistic number of rows.** With 500,000 delivered
events, counting the dead ones took 16.9 ms without V31's index and 0.04 ms with it. Each was a
single run on a laptop.

**Source:** [ADR-053](../adr/ADR-053-issue-text-search.md),
[ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) and `ListingIntegrationTest`.

## Your turn

1. Remove the organization lock and run `OwnerInvariantConcurrencyIntegrationTest`. Draw the order
   of events that leaves no owner.
2. Would `SERIALIZABLE` isolation also prevent it? What would each request then have to handle?
3. The `REQUIRES_NEW` deadlock needed 10 requests at once. Would a pool of 20 fix it?
