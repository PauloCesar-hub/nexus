# ADR-024 - Audit trail: written in the business transaction, append-only, read per tenant

**Status:** Accepted (amends ADR-008 for the audit context only)
**Date:** 2026-11-24

## Context

ROADMAP Phase 4 asks for an audit log: who did what, in which organization,
and when. The `audit_events` table has existed since V1, unused. Three
questions mattered:

1. **When** to write. Options: after commit, as ADR-008 requires for every
   other listener, or inside the business transaction.
2. **What** may be stored, given that the log is immutable.
3. What **`tenant_id`** means for events that belong to no organization
   (ROADMAP 4.4).

## Decision

### Write path (4.1/4.2)
- New bounded context `audit`. `AuditRecorder` listens to the **integration
  events** of every context.
  - Those events moved from `<context>.domain.event` to
    `<context>.application.event`, because only integration events may be
    consumed by another context.
  - 16 event types in all: organization, members and roles, projects and
    their visibility, membership and archive, issue lifecycle and comments,
    and user registration.
- **`BEFORE_COMMIT`, in the business transaction.** This is the one sanctioned
  exception to ADR-008. `EventListenerRules` allows it only in
  `audit.application`, and a self-test proves that.
  - The action and its record commit **together or not at all**. No crash
    between the two can lose a record.
  - **"No audit, no action."** If the audit write fails, the action rolls
    back.
  - The request keeps **one** pool connection. AFTER_COMMIT + REQUIRES_NEW
    would hold two per write, which is the deadlock pattern found in
    ADR-023.
  - Cost: one extra INSERT per audited write, in the same transaction.
- **Tenant.** It is the event's organization when the event carries one,
  otherwise the request's `TenantContext` (ADR-022).
  - Both present but different means a cross-tenant bug, and so does a
    tenant-scoped event with no tenant at all. Either one throws, failing the
    action.
  - The whole suite (504 tests, every write path) found no such flow.
- **Actor:** the authenticated caller. For registration, which is anonymous,
  it is the new user.
- **Metadata holds identifiers and enum values only** (for example
  `{"from": "BACKLOG", "to": "IN_PROGRESS"}`).
  - It never holds titles, comment bodies, names or e-mails. An append-only
    log cannot honour an erasure request, so it must not hold anything one
    could ask to erase.
  - `jsonb` does not keep key order, so clients must read fields by name.

### Append-only (4.2)
- V16 adds triggers that refuse **UPDATE, DELETE and TRUNCATE** on
  `audit_events`, whoever issues them.
- `REVOKE` would not work: the application's role owns the table, and owners
  bypass grants.
- The error uses the default SQLSTATE (P0001). A class-42 code made Spring
  report it as "bad SQL grammar".
- **Hash-chaining was considered and deferred.** A per-tenant chain
  serializes every write of a tenant on the chain head (a lock per tenant per
  write). The trigger already stops the application and its role. Against a
  database superuser, the right tool is shipping the trail to external
  write-once storage (Phase 9/10), not a chain kept in the same database.

### Platform events (4.4)
`tenant_id` is now **nullable**, and NULL means a platform-level event
(`USER_REGISTERED`: a user exists before any organization). These records are
**never** visible through an organization's audit API. A platform-admin read
side is future work.

### Read API (4.3)
`GET /organizations/{id}/audit-events?type=&actorId=&resourceId=&limit=&cursor=`
- The new permission **`audit.read`** (V16) goes to OWNER and ADMIN.
  - A MEMBER gets 403.
  - A non-member gets the organization 404, byte-identical to a nonexistent
    one.
- Results come newest first, with keyset pagination on `(occurred_at, id)`.
  The cursor is bound to its filters, so reusing it with other filters gives
  400. An unknown `type` also gives 400.
- Index `idx_audit_events_tenant_occurred (tenant_id, occurred_at, id)`
  replaces the two single-column indexes. An EXPLAIN on 300 rows shows it
  used, with no Sort.

## Coverage (ROADMAP 4.5, same day)
30 event types are recorded. 4.5 added the following, each through a new
integration event:

| Area | Events |
|---|---|
| Labels | `LABEL_CREATED`, `LABEL_UPDATED`, `LABEL_DELETED`, `ISSUE_LABEL_ADDED`, `ISSUE_LABEL_REMOVED` |
| Comments | `COMMENT_EDITED`, `COMMENT_DELETED` |
| Account security (platform level, tenant NULL) | `LOGGED_IN`, `LOGGED_OUT`, `PASSWORD_CHANGED`, `PASSWORD_RESET`, `ACCOUNT_DEACTIVATED`, `EMAIL_VERIFIED`, `REFRESH_TOKEN_REUSE_DETECTED`, `EXTERNAL_ACCOUNT_PROVISIONED` |

- **The OIDC gap.** `EXTERNAL_ACCOUNT_PROVISIONED` closes a gap: OIDC
  provisioning (ADR-021) created users without publishing any event.
- **Only real changes.** Idempotent writes (put or take a label, logout)
  are recorded only when something actually changed. Repeating them leaves
  no extra record.
- **Actor.** For account-security events, the actor is the authenticated
  caller, otherwise the account itself (reset link, refresh, logout and
  OIDC sign-in are all anonymous).
- **Deliberately not recorded:**
  - **Failed logins.** Their transaction rolls back, there is often no user,
    and the e-mail as typed is personal data. The login throttle (ADR-023)
    and the logs cover them.
  - **Successful refreshes.** One every 15 minutes per session is volume
    without value. Only reuse, which signals theft, is recorded.
- **Guard.** `AuditCoverageArchitectureTest` fails when any record in an
  `*.application.event` package has no `AuditRecorder` mapping. Adding an
  action without an audit record is now a build failure.
- **Mutation testing** for 4.5 killed 7 of 7 mutants:
  - an unmapped event;
  - an idempotent attach audited anyway;
  - a repeated logout audited;
  - reuse not recorded;
  - a platform event without an actor;
  - a label name in the metadata;
  - a reset recorded as a change.

## Consequences
- When Phase 5 brings the outbox, the recorder may move to consuming from it.
  The "same transaction" guarantee then becomes "same transaction as the
  outbox row".

## Verification
- `AuditTrailIntegrationTest` (9 tests) covers:
  - a 14-step scenario where every record has the right tenant, actor,
    resource and metadata, newest first;
  - no user text or e-mail stored;
  - registration recorded with a NULL tenant and invisible to organizations;
  - UPDATE, DELETE and TRUNCATE refused;
  - **no audit, no action**: a test trigger refuses the ISSUE_CREATED insert,
    and the issue is rolled back;
  - read permissions, with a 403 for a MEMBER and a byte-identical 404 for a
    stranger;
  - another tenant's actions never appear;
  - pagination, filters, and cursors bound to their filters;
  - EXPLAIN index usage.
- `AuditRecorderTenantTest` covers the tenant resolution, including both
  refusals.
- `EventListenerRulesSelfTest`: BEFORE_COMMIT is allowed only in an audit
  application package.
- Mutation testing killed 8 of 8 mutants:
  - an AFTER_COMMIT recorder;
  - no append-only trigger;
  - reads without the permission;
  - a query without the tenant filter;
  - the title stored in metadata;
  - a mismatched tenant accepted;
  - a cursor not bound to its filters;
  - no actor.
