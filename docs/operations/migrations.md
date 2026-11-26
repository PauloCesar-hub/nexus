# Zero-downtime database migrations

ROADMAP 12.6, ADR-060. Flyway owns the schema (`db/migration`).

## The rule

During a rolling deployment, release N and release N-1 run **at the same time
against the same schema**. Every migration must therefore keep the previous
release working. And no statement may hold a lock that stops traffic.

This is enforced in three places:
- `MigrationSafetyTest` lints every migration after V30 (see the rules below).
- `lock_timeout` makes a migration fail fast instead of queueing behind a long
  transaction.
- Code review, using the checklist at the end of this page.

## Expand / contract

Never change something in place. Spread the change over releases:

| Step | Release | Schema change | Code |
|---|---|---|---|
| **Expand** | N | Add the new thing, nullable or with a default, NOT VALID constraints | Writes both old and new; reads old |
| **Migrate** | N (or a job) | Backfill in batches; `VALIDATE CONSTRAINT` | Reads new, falls back to old |
| **Contract** | N+1, after N is everywhere | Drop the old thing (with an explicit `migration-safety` marker) | Uses only the new |

Example: renaming `issues.title` to `issues.summary`.
1. **Expand.** `ADD COLUMN summary text`. The code writes both columns.
2. **Migrate.** Backfill `summary` in batches. The code reads `summary`.
3. **Contract.** A later release drops `title`.

`RENAME COLUMN` in a single step would break release N-1 the moment the
migration ran.

## Rules the linter enforces (`MigrationLinter`)

| Rule id | Unsafe | Safe pattern |
|---|---|---|
| `index-not-concurrent` | `CREATE INDEX ... ON existing_table` | `CREATE INDEX CONCURRENTLY`, in a migration of its own |
| `concurrent-index-alone` | `CONCURRENTLY` mixed with other statements | One statement per file: it cannot run in a transaction |
| `drop` | `DROP TABLE` / `DROP COLUMN` | Only as a contract step, with a marker |
| `rename` | `RENAME` table/column | Add, copy, switch, drop later |
| `column-type` | `ALTER COLUMN ... TYPE` (rewrites the table) | New column + backfill + switch |
| `set-not-null` | `SET NOT NULL` (full scan under lock) | `ADD CONSTRAINT ... CHECK (c IS NOT NULL) NOT VALID`, then `VALIDATE CONSTRAINT`, then `SET NOT NULL` (Postgres skips the scan) |
| `add-not-null-without-default` | `ADD COLUMN c INT NOT NULL` | `ADD COLUMN c INT NOT NULL DEFAULT 0` (constant default: no rewrite) |
| `constraint-not-valid` | `ADD FOREIGN KEY` / `CHECK` | `... NOT VALID`, then `VALIDATE CONSTRAINT` in a later statement |
| `lock-table` | `LOCK TABLE` | Don't |

**Exempt:** statements on a table created in the same migration. Nobody uses
it yet.

**When a rule genuinely does not apply,** say why in the file. A marker for
an unknown rule, a short reason, or a marker that allows nothing all fail the
test:

```sql
-- migration-safety: allow drop -- contract step: column unused since 1.4 (ADR-0xx)
ALTER TABLE issues DROP COLUMN legacy_flag;
```

**V1-V30 are the baseline.** They were applied before these rules and are
never edited. The linter flags several of them, which is how we know it
works: V3, V8 and V29 build indexes in place, V7 drops a table, and V19 runs
`SET NOT NULL`. V19 is exactly the one `flyway-upgrade.md` says needs the old
instances stopped.

## Locks: fail fast, retry

- **Every migration runs with `lock_timeout`** (`db/callback/beforeEachMigrate.sql`;
  `NEXUS_FLYWAY_LOCK_TIMEOUT`, default `5s`).
  - Without it, an `ALTER TABLE` waiting for one long transaction makes every
    query on that table wait behind it. That is a full outage caused by a
    "fast" migration.
  - With it, the migration fails, its transaction rolls back, the instance
    does not start, and the rollout stops. Retry when the long transaction is
    gone.
- **Flyway has its own connections** (`spring.flyway.url`, same database) and
  closes them afterwards, so the session timeout never reaches the
  application's pool. A test borrows every pooled connection to check it.
- **Flyway's lock is a session advisory lock**
  (`spring.flyway.postgresql.transactional-lock: false`).
  - With Flyway's default lock, held in an open transaction,
    `CREATE INDEX CONCURRENTLY` waits for Flyway itself and never finishes.
  - A test shows it fails with the default and passes with ours.
- **A failed `CREATE INDEX CONCURRENTLY` leaves an INVALID index.** Drop it
  (`DROP INDEX CONCURRENTLY ix_name`), then re-run.

## Backfills

- **Batch them** (`UPDATE ... WHERE id IN (SELECT id ... LIMIT 1000)`) so
  each transaction is short.
- **Run big ones** as an idempotent job or repeated migration steps, not as
  one statement over millions of rows.
- **Decide from current state** (`WHERE new_col IS NULL`), so a retry is
  harmless.

## Rolling back = rolling forward

- **There are no down migrations.** Flyway Undo is not used.
- **The application rolls back, the schema does not.** Thanks to
  expand/contract, release N-1 runs fine on schema N. Redeploy N-1; the extra
  columns and tables are ignored.
- **A broken migration is fixed by a NEW migration.** Applied migrations are
  never edited: `validate-on-migrate` stops the boot on a checksum change.
- **Data loss is the one thing a rollback cannot fix.** That is why
  contract steps (drops) wait a release and need a marker.
- **Before a risky migration,** rehearse it on a restored copy of production
  (`flyway-upgrade.md`).

## Configuration (`application.yml`)

| Setting | Value | Why |
|---|---|---|
| `baseline-on-migrate` | `false` (`NEXUS_FLYWAY_BASELINE_ON_MIGRATE`) | On a non-empty database without history it would mark it migrated and silently skip everything |
| `validate-on-migrate` | `true` | An edited applied migration stops the boot |
| `out-of-order` | `false` | Versions only go up |
| `clean-disabled` | `true` | `clean` drops everything |
| `postgresql.transactional-lock` | `false` | `CREATE INDEX CONCURRENTLY` must be able to finish |
| `placeholders.lockTimeout` | `5s` | See "Locks" |

## Review checklist for a migration PR

- [ ] Does release N-1 still work on this schema? It still reads and writes
      the old columns.
- [ ] No in-place rename, type change or drop, unless it is a marked
      contract step.
- [ ] New indexes on existing tables are `CONCURRENTLY`, one per migration.
- [ ] New constraints are `NOT VALID` plus `VALIDATE`.
- [ ] The backfill is batched and idempotent.
- [ ] It was rehearsed on a copy, if the table is big.
