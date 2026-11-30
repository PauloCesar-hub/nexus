# Row-level security lab (threat model R1)

**A prototype, not a decision.** Nothing in the application uses row-level security (RLS). This
lab tests PostgreSQL on its own, so that an ADR can be based on evidence.

```bash
tests/prototypes/rls/lab.sh     # needs Docker. Uses its own throwaway container
```

## Results (2026-11-30)

**Environment:** one laptop, Docker Desktop on arm64, `pgvector/pgvector:0.8.1-pg16`. Section 4 ran
pgbench **inside the database container**, with 4 clients for 8 s per run and two runs each. A
real network would make each round trip slower. The tables are simplified copies of the real ones,
and the `issues` table here has an `organization_id` column that **the real one does not**.

### 1. Who RLS protects against

These are the rows each role saw with no tenant set, out of 200,000:

| Role | RLS enabled | With `FORCE` as well |
|---|---|---|
| **Superuser** (like compose and the tests) | 200,000 | **200,000** |
| Table owner | 200,000 | 0 |
| Separate role | Not measured | **0** |

- **A superuser always bypasses RLS.** Tests that connect as one cannot prove that it works.
- **The owner can turn RLS off.** A separate role cannot.
- **RLS therefore needs a separate application role**, which also addresses part of R4.

### 2. Queries without a tenant filter

With another organization's tenant set:
- **Blocked:** reading, updating and deleting the victim's rows affected **0 rows**. Inserting a row
  for the victim was refused.
- **Not blocked: foreign keys.** A row could still refer to the victim's rule, because PostgreSQL
  does not apply RLS to foreign key checks. **The application must still check ids sent by users.**
- **Not blocked: changing the tenant.** SQL that sets the tenant to the victim can read its rows.
  **RLS helps when a filter is forgotten, but not when an attacker can run any SQL.**

### 3. Pooled connections

| How the tenant was set | The next use of the connection |
|---|---|
| For the transaction: `set_config(..., true)` | Sees 0 rows. **Safe** |
| For the session: `set_config(..., false)` | Sees the previous tenant's 200 rows. **This leaks data** |

**On a reused connection, the setting becomes an empty string, not NULL.** Without `NULLIF`, the
policy then fails with `invalid input syntax for type uuid: ""`. A test that always opens a new
connection would miss this.

### 4. Cost of the usual query, by project

It still uses its index. Run 1 / run 2:

| | Average time | Transactions per second |
|---|---|---|
| No RLS | 0.537 / 0.538 ms | 7,444 / 7,442 |
| No RLS, plus a call to `set_config` | 0.711 / 0.709 ms | 5,625 / 5,641 |
| RLS, plus the same call | 0.711 / 0.721 ms | 5,624 / 5,546 |

**Nearly all of the added cost is the extra round trip,** about 0.17 ms here. The policy itself
added almost nothing: the two runs with that call are within 2 % of each other. The runs without
RLS used a superuser, so the roles also differ.

### 5. Text search gets slower

| | Rows from the index | Execution time (one run) |
|---|---|---|
| No RLS | 20 | 0.26 ms |
| RLS | **2,000** (every issue in the project) | **8.09 ms** |

**Why.** The text search operator (`@@`) is not marked `LEAKPROOF`. PostgreSQL must apply the
policy first, so it cannot use the **text** part of the index. It finds every issue in the project
and then checks each one. **The larger the project, the slower the search.**

Results are still correct, so a functional test would not notice. Marking the function
`LEAKPROOF` would require a superuser and a promise that it cannot reveal hidden data. We have not
shown that to be true, so **we should not do it**.

## Java prototype (2026-11-30)

It covers **`alert_rules` only** and lives **only in test code**. It is off by default:

```bash
cd apps/api && ./mvnw clean test -Dtest=RlsPrototypeIntegrationTest -Dnexus.test.rls=true
```

`TenantSettingDataSource` tells PostgreSQL the current tenant just before a statement is created.
It applies only to the current transaction. The application uses an ordinary role that does not
own the table, and Flyway uses the owner's account. **No production code changed.**

### What works

`RlsPrototypeIntegrationTest` has 7 tests. Its queries have **no tenant filter**:
- **The tenant can be set partway through a transaction,** after the access check. Before that, no
  rows are visible. Afterwards, only that tenant's rows are.
- **Nothing stays on pooled connections:** checked 30 times, after commits and rollbacks.
- **One thread can switch between tenants,** as a worker thread does.
- **Rolling back to a savepoint also undoes the tenant setting,** so it is sent again.
- **One transaction made one extra round trip** for five queries with the same tenant. A change
  of tenant or a rollback to a savepoint needs another one.

Two mutants were caught: a tenant setting that lasts for the session, and a rollback that the
prototype ignores.

### The main test: remove the application's check

`AlertRuleService` was changed in a separate worktree so that it no longer checked that the rule
belongs to the project. The route sweep then attacked it:

| | Response to another tenant's rule id | Compared tables |
|---|---|---|
| RLS off | **500**, which reveals that the rule exists | Unchanged: `AuditRecorder` refused the change |
| RLS on | **The same 404** as for an unknown id | Unchanged |

An administrator account compared the tables. **The first version of this check used the
application's role.** With RLS on and no tenant, that role saw no rows before or after, so the
comparison proved nothing for `alert_rules`.

### All integration tests, with RLS on

**First run:** 527 of 543 tests passed, 15 failed and 1 was skipped. The results include the worker
code paths that those tests cover. **No failure was traced to the application's behaviour under
RLS:**

| Failures | Cause |
|---|---|
| 8 | The test creates functions, or creates or drops a schema. The ordinary role is not allowed to |
| 2 | Flyway could not create the test's schema, for the same reason |
| 1 | The role was not allowed to change the audit trail, so the test never reached the trigger it checks |
| 3 | The test reads `alert_rules` directly, with no tenant, and sees no rows |
| 1 | **`ANALYZE` only gave a warning,** because the role does not own the table. With old statistics, the planner chose another index. With an administrator running `ANALYZE`, it passed |

Two of these failures were fixed with `adminJdbc()`: one that read `alert_rules` directly, and the
`ANALYZE` one. Those test classes passed again, with RLS on and off. The other 13 were **not
fixed**, and the whole suite was **not run again** with RLS on.

**Some passing tests may prove nothing.** For example, one count in `TenantIsolationIntegrationTest`
still uses the application's role, which sees 0 `alert_rules` rows before and after. Before
adopting RLS, every "nothing changed" check must use an administrator account.

**With RLS off,** a full `./mvnw clean verify` passed: 1,169 tests, 0 failures and 11 skipped. Seven
of the skipped tests are the prototype's. It ran **before** the two fixes above. The two changed
test classes then passed with RLS off.

### The main risk: queries outside a transaction

Outside a transaction, a query returns **no rows and no error**, even when a tenant is set. Data
stays private, but a missing `@Transactional` looks like "nothing found". Before adopting RLS,
this must become an error.

## What is still unknown

- **The tables used to check access** (such as `projects` and `organization_members`). They are read
  before the tenant is known, so this policy does not fit them.
- **Issues.** They need a tenant column and a way to keep text search fast.
- **Background jobs that cover several tenants.** The existing ones do not read `alert_rules`.
- **Other tables, vector search, and the effect on whole requests** under load.
- **Deployment:** creating the new role, running the previous version during a rollout, and rolling
  back.
