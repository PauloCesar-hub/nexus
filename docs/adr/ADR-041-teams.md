# ADR-041 - Teams: named groups of organization members

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 8.4 asks for teams, listed in the brief's feature set: the model and
its APIs. Operations need a name for "who": the payments on-call, the
platform team. Automations (8.5) will route incidents and deployments to
someone, and that someone is a team.

## Decision

### A new bounded context: `team`
- It reaches organizations through `OrganizationAccessService` (access,
  permission, membership lock) and users through `UserDirectory.summariesOf`
  (one query, no N+1). Both are references by id (R6).
- A team belongs to **an organization**, not to a project. The same people
  work across many projects, and ownership of projects or environments can
  later point to a team by id.

### The model
- **`slug`** is the stable identifier: lower-case, 1–40 characters, unique per
  organization, **archived teams included**. It never changes after creation,
  because it is what other systems and URLs will hold on to.
- **`name`** and **`description`** are free text: up to 100 and 1,000
  characters, stored verbatim, never rendered (ADR-016).
- **Renames require `expectedVersion`** (409 `version_conflict`). Two admins
  editing the same team must not silently overwrite each other.
- **Never hard-deleted.** Archive and restore are idempotent; an archived team
  is read-only (409 `team_archived`) except that people can still be
  **removed** from it.

### Members
- **A set:** `PUT /teams/{id}/members/{userId}` adds and
  `DELETE .../members/{userId}` removes. Both are idempotent: 201 means added
  now, 204 means no change or removed. A repeat records nothing in the audit
  trail.
- **Only members of the organization:** someone outside it gets a 400. Bob
  cannot add Alice, who belongs to another organization, to his team. That is
  tested.
- **Leaving the organization removes you from its teams in the same
  transaction.**
  - `team_members.organization_member_id` references `organization_members`
    with `ON DELETE CASCADE`, the pattern V19 introduced for project grants.
    No consumer is needed and there is no window in which a removed person is
    still in a team.
  - The cascade does not emit `TeamMemberRemoved`. The removal from the
    organization is the audited action.
- **The race "added while being removed":**
  - Adding locks that membership (`lockMembershipId`, `SELECT ... FOR
    UPDATE`). If the removal is in flight, the add waits, then finds the
    membership gone and answers a clean 400, with no FK violation (500) and
    no orphan row.
  - This is a deterministic test: the removal holds the row, the add is seen
    waiting in `pg_stat_activity`, and the removal commits.
- **At most 200 members per team,** counted under the **team** row lock.
  Tested: 6 concurrent adds for 2 free slots, exactly 2 succeed. The member
  list is therefore not paginated.

### Permissions
- A new permission, **`team.manage`**, for OWNER and ADMIN. It is added in V25
  together with the enum, which `RbacIntegrationTest` keeps in sync.
  - It covers creating, renaming, archiving and restoring teams, and changing
    their members.
  - Why not `member.manage`: shaping teams is not the same power as inviting
    people into the organization. A future role may hold one and not the
    other.
- **Reading** (teams, a team, its members) needs only membership in the
  organization.
- Everything starts with organization access. Another tenant's ids are the
  same 404 as a nonexistent organization, and every write was tried across
  tenants, with right and wrong versions, leaving the database untouched.

### Listing and audit
- `GET /organizations/{id}/teams` is oldest first, keyset on
  `(created_at, id)` over `idx_teams_organization_created`. The EXPLAIN plan
  is asserted.
- **Tenant escape needs both shapes of path.** Mutation testing showed that
  removing the "team belongs to this organization" filter broke no test.
  Every cross-tenant test had put the OTHER organization in the path, so the
  organization check always failed first. The decisive case is
  `/organizations/{bob}/teams/{alice's team}`: Bob's own organization with
  Alice's team. Without the filter, Bob could read that team and add his own
  members to it. It is now tested (reads and writes) and is a CLAUDE.md rule.
- **Audit:** `TEAM_CREATED`, `TEAM_UPDATED`, `TEAM_ARCHIVED`,
  `TEAM_RESTORED`, `TEAM_MEMBER_ADDED` and `TEAM_MEMBER_REMOVED`. Ids only;
  names and descriptions are user text.

## Consequences
- 8.5 automations can target a team: notify the team that owns the project or
  the environment.
- Not in 8.4, on purpose:
  - roles inside a team (lead, member);
  - nested teams;
  - project or environment ownership by a team: the next link, by id, when
    automations need it;
  - on-call schedules.
