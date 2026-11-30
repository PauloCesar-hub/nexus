# ADR-069 - Organization overviews: one source of visibility, one read per context

**Status:** Accepted
**Date:** 2026-11-30

## Context

The web client needs a dashboard for an organization: issues by status, the caller's issues, recent
changes, incidents and deployments. Until now every listing covered one project. Adding up project
pages in the web client would be slow and wrong, and it would put the visibility rule in a second
place. **A total is a leak too:** one that counts a private project's issues reveals its activity.

## Decision

- **One source of visibility.** `VisibleProjectsQuery` (project context) returns the ACTIVE
  projects of one organization that one caller can see, using the ADR-014 rule. A caller who is
  not a member gets the same 404 as for an organization that does not exist. Other contexts filter
  by the ids it returns and never repeat the rule.
- **One endpoint per context,** because a context does not read another's tables:
  - `GET /organizations/{id}/issue-overview`: totals by status, the caller's 10 most recently
    updated open issues (and how many there are), and the 10 most recently updated issues;
  - `GET /organizations/{id}/incident-overview`: the number of unresolved incidents and the 5 newest;
  - `GET /organizations/{id}/deployment-overview`: the 5 latest deployments.

  The web client shows what loads. A block that fails says so, and never looks like "nothing here".
- **Bounded, and open about it.** An overview covers the 200 newest visible projects
  (`MAX_PROJECTS`). With more, `complete` is `false`. The page then says so and shows totals as
  minimums ("12+").
- **Left out:** archived projects, trashed issues, and deployments of archived environments.
- **"Assigned to you" is filtered by visible projects too.** Unassigning someone who lost access is
  asynchronous (ADR-015), so the assignment alone does not prove access.
- **The overview repositories do not check access.** They take ids from `VisibleProjectsQuery`
  only, and their Javadoc says so.
- **Nothing is cached.** A change of visibility, role or membership applies to the next request.

### Queries
- **Totals:** new index `idx_issues_project_status (project_id, status) WHERE deleted_at IS NULL`
  (V34, `CONCURRENTLY`). `status` was already indexed, so status changes already had to update
  indexes. They now update one more.
- **Recent changes and deployments** read a few rows per project or environment (`LATERAL`) from
  existing keyset indexes.
- **Assigned issues** start from the person (`MATERIALIZED`), then filter by project. Otherwise the
  new index made PostgreSQL combine two indexes.

| Query | Without V34 | With V34 |
|---|---|---|
| Totals by status, 100,000 visible issues | 116 ms | 10 ms |
| Recently updated | 3.1 ms | 1.1 ms |
| Assigned, not materialized | 0.3 ms | 6.9 ms |
| Assigned, materialized (what runs) | not measured | 0.2 ms |

**Environment:** PostgreSQL 16 (`pgvector/pgvector:0.8.1-pg16`) with default settings, in Docker on
one laptop. There were 1,000,000 issues in 1,000 projects, and 100 projects were visible. The table
was vacuumed and analyzed, and each figure is the `EXPLAIN ANALYZE` time of the last of three runs.
They compare these queries with each other and do not predict production. The index took 7 MB. A
first set of figures was discarded because its `VACUUM ANALYZE` had failed.

## Consequences
- **The totals still read one index entry per visible issue.** Organizations with millions of
  issues will need stored counters, which must follow visibility too.
- **Recently changed rows need heap reads** until autovacuum runs, so busy tables will be slower
  than the figures above.
- **Opening the dashboard makes 4 API calls,** and the visible projects are read three times. The
  three overviews are separate reads, so they can be from slightly different moments.
- **The dashboard does not update live.**
- **"Recently updated" means changes to the issue itself.** New comments and label changes do not
  count.

## Verification
- `OverviewIntegrationTest` (12 tests): private projects before and after joining and leaving, a
  visibility change, a demoted admin, a former member, an outsider (the same body as for a missing
  organization), another organization of the same caller, an issue still assigned after access was
  lost, the trash and archive rules, exact totals, and the limit at 200 and 201 projects.
- `OverviewPlansIntegrationTest` runs EXPLAIN on the exact issue and deployment SQL, over 40,000
  issues and 20,000 deployments, with no planner option disabled. **The incident queries have no
  plan test.**
- `TenantRouteSweepIntegrationTest` also attacks the three new routes.
- **Mutation testing: 8 of 8 caught.** They include private projects shown to every member, no
  membership check, and assigned issues outside the visible projects. The mutant without
  `MATERIALIZED` survived at first, because at the test's volume the planner chose the same index.
  The plan test now checks for the materialized step.
- The browser test (`apps/web/e2e/smoke.mjs`) compares an owner and a member before and after a
  private project is created. Only the owner's totals change.

**Not measured:** the endpoints under load, and the incident and deployment queries at a larger
volume. **Not tested in a browser:** the messages for a failed block and for partial totals.
