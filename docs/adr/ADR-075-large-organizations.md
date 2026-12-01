# ADR-075 - Large organizations: search, one incident list, and repeated failures as notes

**Status:** Accepted
**Date:** 2026-12-01

## Context

The owner filled the local database with a simulated company of 100 people, 42 projects and 2,549
issues. It showed five problems:
- 39 active projects in one list, with no search and no way to see the archived ones;
- 49 unresolved incidents, and the dashboard shows only 5;
- one incident for every failed deployment, even in the same place;
- a list of 100 people to choose an assignee from;
- incident titles such as `error_rate GT 5.000000 (observed 8.700000)`.

The owner approved fixing all five.

## Decision

### Project search
- **`GET /organizations/{id}/projects?q=`** finds text in the name or the key, over the same visible
  projects as before. Access is checked before `q`. The text is part of the cursor's fingerprint.
- **Case and common accents do not matter** ("notificacoes" finds "Notificações"). PostgreSQL's
  `translate` is applied to BOTH sides, so a letter missing from the list still matches itself.
  `unaccent` would need an extension. `%`, `_` and the escape character are only text.
- **No index for the text.** It filters one organization's projects, using the order and index the
  list already has. With many thousands of projects it would need one.

### One incident list for the organization
- **`GET /organizations/{id}/incidents?unresolvedOnly=`** lists them newest first, with keyset pages.
- **The projects come from `VisibleProjectsQuery` again on every page** (ADR-069), so a cursor never
  keeps access to a project the caller has lost. Above 200 visible projects it covers only the
  newest ones and answers `complete: false`. Archived projects are left out.
- **V37 and V38 add the `(organization_id, opened_at, id)` indexes,** one of them for unresolved
  incidents only. `organizationId` in the query is there for the index: it is not the access check.

### Repeated failures become notes
- **While an incident from the same automation and environment is unresolved, another failure adds a
  note to it.** The run is `DONE` and points to that incident. After the incident is resolved, the next
  failure opens a new one. Incidents opened by hand, by an alert or by another automation are never
  reused.
- **The project row lock protects this rule.** `AutomationConsumer` takes it before acting, and every
  status change takes it too. So an incident cannot be resolved between the check and the note.
- **There is no unique index.** Existing databases already have several unresolved incidents for the
  same automation and environment, so creating one would fail. The newest one gets the note.
- **A note does not fire `INCIDENT_OPENED`,** so the other automations do not repeat theirs.
- **A failure with another status** (for example `ROLLED_BACK` after `FAILED`) is also a note. The
  severity does not change.
- **This changes ADR-042,** where every matching failure opened an incident.

### Smaller changes
- **Assignee search** (web, with more than 10 people) ignores case and accents. The chosen person
  always stays in the list: a select without its chosen option would submit someone else. The search
  field has no name and is outside the form, so it is never sent.
- **Titles of incidents opened by alert rules** use words and no extra zeros: `error_rate is above 5
  (observed 8.7)`. Existing titles do not change.

## Consequences
- **The number of incidents no longer equals the number of failed deployments.** The notes and
  automation runs show each failure.
- **An incident that nobody resolves keeps collecting notes,** with no limit.
- **During a rolling update, an older worker still opens one incident per failure.**
- **Assignee search covers only the first 100 members** (ADR-073). Larger organizations need a search
  in the API.
- **The project list still loads 50 projects at a time.** Search covers all of them.

## Verification
On 2026-12-01, locally (macOS arm64, JDK 25, Node 26, Chrome), on throwaway containers and in a
separate git worktree:
- **`./mvnw clean verify`:** 1315 tests, 0 failures, 4 skipped. They include 6 failures at the same time
  (one incident, five notes), a project lost between two pages, and equal timestamps across page
  boundaries.
- **Query plans:** with 100,000 incidents in 200 projects, 1 in 50 unresolved, both lists use
  their index with no sort, on the first page and after a cursor. The query is built in JPQL, so the
  test uses the same SQL written by hand. Nothing was timed.
- **Mutation tests:** 17 of 17 were caught. Among them: incidents of every project, a search that skips
  the visibility rule, no project lock, and a failure added to a resolved incident.
- **Web:** 243 unit tests, types, lint and the production build passed. `apps/web/e2e/scale.mjs`
  (new) passed 25 of 25 checks, and `apps/web/e2e/smoke.mjs` passed 170 of 170.
- **Screenshots** of the project list, the incident list and the issue page, at 1280 px and 360 px. Not
  every one was looked at.

**Not tested:** load, a rolling update with an older worker, a database with the `C` collation, other
browsers, a screen reader, CI, kind and the Docker image.
