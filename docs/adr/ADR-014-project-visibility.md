# ADR-014 - Per-project visibility (ORGANIZATION | PRIVATE)

**Status:** Accepted
**Date:** 2026-11-23
**Decided by:** project owner (per-project setting, defaults); design by review.

## Context

ROADMAP 2.3. `project_members` was populated but ignored: every organization
member saw every project and issue. Two models were on the table -
organization-wide visibility, or per-project membership. The owner chose
**both, configurable per project** (the GitHub/Jira model).

## Decision

- `projects.visibility`: `ORGANIZATION` (every org member) or `PRIVATE`
  (project members + whoever holds `project.manage`, i.e. OWNER/ADMIN).
- **Defaults** (owner decision): projects that existed before V6 became
  `ORGANIZATION` (nobody silently loses access); new projects are `PRIVATE`
  unless the request says otherwise (secure by default). The DB column
  default is also `PRIVATE`.
- Enforcement lives in ONE place, `ProjectAccessService.getForMember`,
  which every project and issue read/write already goes through. A PRIVATE
  project the caller may not see is the **same 404** as a nonexistent one
  (CLAUDE.md tenant rule, applied one level down).
- Listing filters in the same query: `visibility = 'ORGANIZATION' OR EXISTS
  (project membership)` (skipped for `project.manage`), paged by
  `idx_projects_org_created`; the semi-join uses
  `uq_project_members_project_user`.
- New permission `project.manage` (OWNER, ADMIN): change visibility, add or
  remove project members. Any project member may leave. Project membership
  requires organization membership.
- **Leaving an organization removes its project memberships**, otherwise
  being re-added later would silently restore access to old PRIVATE
  projects. Done by the project context reacting to
  `MemberRemovedFromOrganization`, now an **integration event** in
  `organization.application.event` (architecture rule R6 forbids consuming
  another context's domain package). AFTER_COMMIT + REQUIRES_NEW (ADR-008);
  if the cleanup ever fails, the stale row grants nothing while the user is
  outside the organization (org membership is checked first) - the residual
  risk is the re-join case until the Phase 5 outbox.
- Visibility change is last-writer-wins (single setting, OWNER/ADMIN only);
  `Project`'s `@Version` turns a true simultaneous write into
  `409 concurrent_update` instead of a 500.

## Verification

- `ProjectVisibilityIntegrationTest`: default PRIVATE; hidden project is a
  byte-identical 404 for project/issues listing, and invisible for issue
  read/create and in the project list; visible to OWNER/ADMIN and project
  members; ORGANIZATION visible to all; switching to PRIVATE revokes
  non-members immediately; MEMBER cannot manage (403), may leave;
  error codes; EXPLAIN of the real visibility-filtered SQL uses
  `idx_projects_org_created` with no Sort.
- Mutation: disabling the departure cleanup makes the "leave and re-join"
  test fail (access restored).
- `VisibilityMigrationIntegrationTest`: real Flyway run to V5, an "old"
  project planted, then V6 -> it is `ORGANIZATION` and the default is
  `PRIVATE`.
- `VisibilityConcurrencyIntegrationTest`: 10 rounds of two simultaneous
  changes -> only 200/409. Mutation: removing the 409 mapping made all 10
  rounds return 500 (so the race is really exercised).
