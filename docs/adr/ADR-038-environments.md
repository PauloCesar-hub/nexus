# ADR-038 - Environments: per-project deployment targets

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 8.1: the "environments" model listed in the brief. It is the first
item of the operations domain. The deployment engine (8.2) deploys a project
to an environment, and incidents (8.3) will often say "in production". This
ADR fixes what an environment is before anything depends on it.

## Decision

### A new bounded context: `deployment`
- It holds environments now and deployments in 8.2. They change together: a
  deployment is always "this project, to that environment".
- Projects are reached only through `ProjectAccessService` (`refForMember`,
  `refForManager`, `requireActive`) and referenced by id (R6, ROADMAP 2.9).

### The model
- An environment **belongs to a project.** It is not shared across projects:
  "production" of the billing service and "production" of the website are
  different targets, with different permissions and history.
- **`name`** is an identifier, not a label:
  - lower-case letters, digits and dashes, 1–40 characters, not starting with
    a dash;
  - trimmed and lower-cased with `Locale.ROOT`;
  - enforced in the domain and again by a CHECK constraint;
  - it will appear in deployment commands and URLs.
- **`tier`** is `DEVELOPMENT`, `STAGING` or `PRODUCTION`.
  - Policy keys on the tier, never on the name: "prod-eu" and "live" are both
    production.
  - 8.2 and 8.3 will use it, e.g. production deployments must pass a health
    check.
- **`organization_id` is copied from the project at creation.** Projects never
  move, so it cannot drift. The deployment worker (8.2) and consumers
  (outbox, ADR-025) can then stay inside the event's tenant without reading
  the project first (ADR-022).
- **`version`, and edits are version-checked:** `expectedVersion` is required
  and a stale one gets `409 version_conflict` with `currentVersion`.
  - A rename or a tier change racing another one is not last-writer-wins
    here, unlike labels. Moving an environment to `PRODUCTION` changes policy,
    so the client must have seen the current state.
  - The read-then-flush race is still caught by `@Version`, as a 409 without
    `currentVersion` (the transaction is rollback-only by then, and our copy is
    stale).
- **Never hard-deleted.** Archive and restore are idempotent: a repeat records
  nothing.
  - Archived environments are read-only (`409 environment_archived`) and
    hidden from the default list (`?includeArchived=true` shows them).
  - Deployments will reference environments, so history must stay resolvable.
- **Names are unique per project, archived ones included**
  (`uq_environments_project_name` gives `409 environment_name_taken`, through
  the adapter's `saveAndFlush`).
  - To reuse a name, restore the archived environment.
  - Two environments that once shared a name would make "deployed to prod"
    ambiguous in history.

### Access
- **Read:** anyone who can see the project. Private projects stay invisible,
  with the same 404 as everywhere else (ADR-014).
- **Create, update, archive, restore:** `project.manage` (403 otherwise) and an
  active project (409 `project_archived`, ADR-017).
- An environment id is always resolved **within the project in the path.** An
  id from another project, or another tenant, is `404 environment_not_found`,
  indistinguishable from an unknown id.

### At most 50 per project, archived included
- The listing is therefore **not paginated**: a deliberate, bounded exception
  to ADR-012.
- The limit is a multi-row invariant. It is checked after `requireActive`,
  which locks the project row (`SELECT ... FOR UPDATE`), so concurrent creates
  serialize (ADR-013). Tested with 6 parallel creates for 2 free slots:
  exactly 2 succeed.
- Hitting it gives `409 environment_limit_reached`.

### Audit and events
- `EnvironmentCreated`, `EnvironmentUpdated`, `EnvironmentArchived` and
  `EnvironmentRestored` are integration events
  (`deployment.application.event`) and are mapped by `AuditRecorder`.
- Metadata is `projectId` and `tier` only. The name is user input and is not
  recorded (ADR-024).

## Consequences
- 8.2 builds deployments on `(projectId, environmentId)` and may key policy
  on `tier`.
- Raising the limit later is a constant change. Paginating the list then
  becomes necessary (ADR-012).
- Not in 8.1, on purpose: environment-level permissions ("only release
  managers deploy to production"), variables or secrets, and ordering or
  promotion paths. Each one needs its own decision once 8.2 shows the need.
