# ADR-067 - Tenant isolation in the database: a separate role first, then row-level security on child tables

**Status:** **Step 1 accepted** by the owner on 2026-11-30, **but not built yet**. Steps 2 and 3
(row-level security) are still **proposed**. None of this is in production code.

**When to build step 1:** after CI is working again and the open branches are on `develop`. It must
be finished before the first real deployment. It changes how deployments run migrations, so CI
must be able to test it. **Decide on step 2 after step 1 is built.**

**Date:** 2026-11-30

## Context

PostgreSQL does not separate tenants (threat model R1). The application does, so one query with a
missing filter could leak another organization's data. The application also uses the account that
owns the tables, which can remove the audit trail's protection (R4).

The evidence is in [`tests/prototypes/rls`](../../tests/prototypes/rls/README.md): a PostgreSQL lab
and a Java prototype that covers **only `alert_rules`**. It shows that:

1. **Superusers bypass row-level security (RLS),** and table owners can turn it off. RLS needs a
   separate account for the application.
2. **RLS worked when the application's own check was removed.** Another tenant's alert rule then
   looked exactly like one that does not exist.
3. **Setting the tenant for the transaction is safe** with pooled connections. Setting it for the
   session leaks it to the next request.
4. **The prototype needed no production changes.** It sends the tenant just before a statement,
   even if the tenant was set partway through the transaction.
5. **It adds at least one round trip** to each transaction that has a tenant and runs a statement.
   That took about 0.17 ms inside the database container and will take longer over a network. For
   a query by project, the policy itself added almost nothing.
6. **Text search gets slower.** The index returned 2,000 rows instead of 20, and the query took
   8.09 ms instead of 0.26 ms (one run each). Larger projects would be affected more.
7. **A query outside a transaction finds nothing and gives no error.**
8. **RLS does not check foreign keys,** and it cannot stop an attacker who can run any SQL.

## Decision

Each step is a separate change. **Only step 1 is approved. Steps 2 and 3 each need their own
approval.**

**Step 1 (accepted): a separate database account for the application.**
- The new account can read and write the data it needs. It owns no tables, is not a superuser and
  cannot bypass RLS. Flyway uses the owner's account.
- It can only add and read audit records, and it cannot remove their protection. **This reduces
  R4**, but the owner's account still can.
- In deployments, Flyway's password must not be available to the running application. **This means
  running migrations separately.** ADR-062 chose to run them at startup, so it would need an
  amendment.
- Tests use the new account. Set-up and "nothing changed" checks use an administrator account.

**This step is useful even without RLS.**

**Step 2 (proposed): RLS on `alert_rules` only.**
- Move the prototype's approach into production code. The tenant setting applies only to the
  transaction, and the policy uses `NULLIF`.
- **A query on a protected table outside a transaction must fail with an error.** How to do this is
  still undecided. If there is no reliable way, **stop here**.
- Run load tests before and after, as ADR-063 requires, and test the rollout and rollback.

**Step 3 (proposed): other child tables that have an organization column,** such as incidents, automations,
environments and deployments. Add them one at a time, after checking every query and background
job that uses each table.

**Not included:**
- **`issues` and its comments:** search would get slower, and `issues` has no organization column.
- **`projects`, `organizations` and memberships:** they are read before the tenant is known.
- **`outbox_events`:** the worker must read events from every tenant.
- **`LEAKPROOF`:** we will not mark the search function this way without proof that it is safe.

## What this would change

- **R1 would be smaller, but not solved.** Issues would still depend only on the application.
- **The application's checks stay.** RLS is a second layer for when a filter is forgotten. Foreign
  keys and ids sent by users still need those checks.
- **More to operate:** two database accounts, permissions for every new table, and another round
  trip for transactions that have a tenant.
- **More to test:** tests could pass because RLS hides rows. At first, our own proof had this
  problem.

## Alternatives

| Alternative | For | Against |
|---|---|---|
| **Keep things as they are** | Nothing more to operate. The route sweep, the access checks and, for audited changes, `AuditRecorder` already protect tenants | One missing filter can still leak data. R4 stays open |
| **Step 1 only** | Reduces R4 without RLS | Does nothing for R1 |
| **RLS on every table** | The most protection | Slows search, and does not fit the tables read before the tenant is known |
| **A schema or database for each tenant** | Strong separation | Migrations, connections and work across tenants become much more complex. Not measured |

## Recommendation

**Approve step 1 now, and decide on step 2 once it is done.** The owner agreed and chose to wait
before building step 1 (see Status). Step 1 reduces a known risk and is
needed for RLS. Step 2 should go ahead only if queries outside a transaction can reliably be made
to fail, and the load tests show an acceptable cost.

## Not verified

- A production database, a managed PostgreSQL service, or a network between the application and
  the database.
- Any table other than `alert_rules` in the Java prototype.
- The effect on whole requests, or any load test with RLS.
- Permissions for the new account, a separate migration step, a rollout or a rollback.
- The full integration suite after the test fixes. The [README](../../tests/prototypes/rls/README.md)
  lists what was and was not run.
