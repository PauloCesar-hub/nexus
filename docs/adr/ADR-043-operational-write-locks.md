# ADR-043 - Operational writes re-check access under locks

**Status:** Accepted
**Date:** 2026-11-25

## Context

The Phase 8 writes check access and then write, in one transaction:
- requesting a deployment;
- creating or changing environments, alert rules and automations;
- opening an incident from a metric sample.

The check (membership, role, project visibility) reads rows that **another
transaction may be changing at the same moment**:
- a member being removed from the organization;
- an ADMIN being demoted;
- the project becoming PRIVATE.

Without locks the write can commit on an authorization that was already
revoked. That is time-of-check to time-of-use (TOCTOU). It is the same class
of race ADR-013 closed for the "last OWNER" invariant. Membership reads may
also come from the read cache (ADR-034), which writes must not trust.

## Decision

- **`ProjectAccessService.lockForOperationalWrite(projectId, caller)`**, in
  the caller's transaction (MANDATORY):
  1. the normal visibility check, which gives a 404 for invisible projects;
  2. lock the **project row** (`requireActive` → `SELECT ... FOR UPDATE`),
     which also gives 409 `project_archived`;
  3. lock the caller's **organization membership** `FOR SHARE`
     (`OrganizationAccessService.lockMembershipForAuthorization`). Removal and
     role changes need that row exclusively, so they wait until this write
     commits; a missing membership is a 404;
  4. **refresh the project and re-check visibility under the locks.** A
     visibility change that committed between steps 1 and 2 is caught.
- **`lockForManagedOperationalWrite`** adds `project.manage`:
  - it checks before locking, so non-managers never take locks;
  - it checks again after locking, against a demotion that raced the first
    check.
- **Used by:**
  - `DeploymentService.request`;
  - `EnvironmentService` writes;
  - `AlertRuleService.create`;
  - `AutomationService.create` and `enable`;
  - `MetricSampleService` when it is about to **open** an incident.
- **Metric samples lock as late as possible.** Rule rows are locked first, in
  query order. The project and membership locks are taken only if an
  incident is actually going to be opened. Most samples breach nothing, so
  they lock nothing on the project, which keeps ADR-040's concern.
- **System consumers use `ProjectAccessService.lockActive(projectId)`**
  (boolean, MANDATORY). It locks the project if it is active and returns false
  otherwise, so a consumer can skip and record `SKIPPED` without catching an
  exception (ADR-042).

### In the same change
- **Realtime (ADR-031):** `StompAccess` refuses deactivated users on every
  subscription and every outgoing message. The topic regex accepts only
  canonical UUIDs.
- **`CacheAside` (ADR-033):** the unbounded per-key generation map is replaced
  by an identity check on the in-flight load, atomic with eviction. An
  invalidated load cannot store its value, and no map grows forever.
- **`FallbackRateLimiter` (ADR-036):** half-open with a **single** probe.
  When the breaker reopens, one request tries Redis while the others keep
  using the local limiter, instead of all of them hitting a recovering Redis.
- **Teams (ADR-041):** re-adding an existing member of a **full** team is the
  idempotent 204 it should be, not a 409 from the cap.
- **docker-compose:** every port is bound to `127.0.0.1`. The development
  infrastructure (Postgres, Redis, RabbitMQ, Keycloak, Mailpit, the API) was
  reachable from any network the laptop joined.

## Consequences
- Operational writes hold the project row and a membership share lock until
  commit, so they serialize per project with each other and with archiving.
  That is acceptable for these low-frequency writes. Content writes (issues,
  comments) keep ADR-017's project lock alone.
- **Watch:** `StompAccess` now reads `users.is_active` per outgoing message per
  subscriber, uncached. Under heavy realtime traffic this is the first query
  to cache (Phase 9 will measure it).
