# ADR-060 - Zero-downtime migrations: expand/contract, a linter, fail-fast locks

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 12.6 asks for:
- zero-downtime migration rules (expand/contract);
- Flyway validation on boot;
- a rollback story.

Instances migrate the schema on boot. During a rolling update the old and new
releases share one schema. Some past migrations needed the old instances
stopped (`flyway-upgrade.md`, V19).

Configuration risks found while doing this:
- **`baseline-on-migrate: true`.** Pointed at a non-empty database without
  Flyway history, the application would mark it migrated and skip everything,
  silently.
- **Flyway runs on the application's Hikari pool.**
- **Flyway's default PostgreSQL lock is held in an open transaction.**

## Decision
- **Expand/contract is the rule** (`docs/operations/migrations.md`): release
  N-1 must keep working on schema N. Drops and renames wait for a later
  release.
- **A linter checks every migration after V30** (`MigrationLinter`,
  `MigrationSafetyTest`, unit-test speed).
  - **Nine rules:** non-concurrent index, concurrent index not alone, drop,
    rename, column type, `SET NOT NULL`, `NOT NULL` without default,
    constraint without `NOT VALID`, `LOCK TABLE`.
  - **Exceptions are explicit:** an in-file marker with a rule id and a real
    reason. Unknown, unreasoned or unused markers fail.
  - **V1-V30 are the baseline** and stay as they are. Pointed at them, the
    linter flags V3, V7, V8, V19 and V29 for exactly what they did.
- **Fail fast on locks.**
  - A `beforeEachMigrate` callback sets `lock_timeout`
    (`NEXUS_FLYWAY_LOCK_TIMEOUT`, default 5s). A migration behind a long
    transaction fails and the rollout stops, instead of queueing every query
    behind itself.
- **Flyway gets its own connections** (`spring.flyway.url/user/password`, same
  database). Two approaches were tried first, and the test refuted both:
  - **`SET` then `RESET`:** Flyway runs `afterMigrate` on a different
    connection, so a pooled connection kept `lock_timeout = 1s`.
  - **`SET LOCAL`:** the callback runs outside the migration's transaction,
    so it had no effect and the migration hung behind the lock.
  - **What works:** Flyway's own connections, closed after migrating. The
    session setting cannot reach the pool.
- **`postgresql.transactional-lock: false`.** With Flyway's default
  (a lock held in an open transaction), `CREATE INDEX CONCURRENTLY` waits for
  Flyway itself. Shown by a test: with the default it fails on the lock
  timeout, and without the timeout it would hang the deploy forever.
- **Flyway hardening:**
  - `baseline-on-migrate: false`, an opt-in by variable;
  - `validate-on-migrate: true`;
  - `out-of-order: false`;
  - `clean-disabled: true`.
- **Rollback means rolling forward.** There are no down migrations. Redeploy
  N-1, which expand/contract keeps compatible, and fix with a NEW migration.

## Consequences
- **`MigrationLockTimeoutIntegrationTest`** runs on the real database, with
  Flyway built from the application's bean. It covers:
  - a blocked migration fails within the timeout, guarded by a watchdog so a
    regression fails instead of hanging;
  - every pooled connection keeps the default timeout;
  - a `CONCURRENTLY` migration completes;
  - with Flyway's default lock, it cannot complete;
  - the wiring: separate connections, no baseline, clean disabled.
- **Mutation testing, 4 of 4 killed:**
  - Flyway back on the pool;
  - Flyway's transactional lock;
  - no `lock_timeout`;
  - baseline on.
- **Migration authors write more steps.** A rename becomes three releases. The
  price is accepted.
- **`HEALTHCHECK`, probes and readiness during migration** belong to 12.3
  (Kubernetes). An instance that fails to migrate never becomes ready.
