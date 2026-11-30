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

## What this does not answer

- **Setting the tenant from Java.** Nexus only learns the tenant partway through a transaction,
  after it has checked access.
- **Background work,** including work that covers several tenants.
- **The tables used to check access** (such as `projects` and `organization_members`). They are read
  before the tenant is known, so this policy does not fit them.
- **Adding a tenant column to `issues`.**
- **Vector search, locks, migrations and the previous version of the application.**
- **The effect on whole requests** under load.
