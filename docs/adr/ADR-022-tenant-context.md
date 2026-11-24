# ADR-022 - Tenant context: the organization of the addressed resource

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 3.3. The request pipeline in the brief is Authentication -> Identity
-> Tenant -> Authorization -> Resource. Until now "tenant" existed only
implicitly, inside each access check. Logs did not say which organization a
request touched, and the audit log (Phase 4) will need it. The ROADMAP asks
three questions: how a request names its tenant (path, header or token claim),
how to resolve it once, and how to make it available to logs and audit.

| Option | Problem |
|---|---|
| `X-Tenant-Id` header | The client asserts it. It can differ from the resource it actually addresses, so every endpoint would have to re-check that they match. That is a new class of bug (confused deputy). |
| Claim in the token | Same problem. It also forces a new token per organization switch and breaks for external IdP tokens (ADR-021). |
| Parse `/organizations/{id}` from the path | Only some routes carry it. `/issues/{id}` and `/projects/{id}` do not. |
| **Organization of the addressed resource, recorded when access is GRANTED** | chosen |

## Decision

- The tenant is never stated by the client. It is **the organization that
  owns the resource the request addresses**, as resolved by the access
  checks that already run on every protected path. Those checks are the
  tenant chain Issue -> Project -> Organization, through
  `*AccessService` -> `OrganizationAccessService`.
- `OrganizationAccessService` calls `TenantContext.enter(orgId)` **only when
  it grants**:
  - after the membership check in `getForMember` (and therefore in
    `requirePermission`);
  - on a positive `isMember` or `hasPermission`.
  - A denied request (404) has **no tenant**.
  - A 403 does have one: the caller is a member operating in that
    organization and was refused an action. That is what an audit needs.
- **One tenant per request.** Entering a second, different organization
  throws `IllegalStateException`, so a cross-tenant code path is a loud 500,
  not silent data mixing. The full suite (477 tests) found no flow that
  touches two organizations.
- The tenant is mirrored into the logging MDC as `tenant_id`, and the
  authenticated caller as `user_id`. The log pattern prints
  `[u=<user> t=<tenant>]` on every line, next to trace and span ids.
- **Cleanup.** `JwtAuthenticationFilter` now wraps the whole request in
  `try/finally` and clears the principal, the tenant and the MDC keys, also
  on early rejections. Tomcat reuses threads, and a leaked tenant would
  mislabel the next request's logs and, later, its audit records.

## Consequences
- Requests that are not about an organization have no tenant: `/me`,
  `/auth/*`, and listing your own organizations. That is correct, not a gap.
- Asynchronous work does not inherit the MDC, for example the after-commit
  mail executor (ADR-019). Mails carry no tenant today. When audit or outbox
  processing goes async (Phase 4/5), it must carry the tenant id
  explicitly, in the record rather than in a thread-local.
- `TenantContext.current()` is the hook for the audit log in Phase 4.

## Verification
- `TenantContextTest` (unit) covers enter, re-enter, a second tenant failing
  loudly, and clear.
- `TenantContextIntegrationTest` (real endpoints; a test interceptor records
  the state at the end of each request) shows:
  - `/organizations/{id}`, `/projects/{id}`, `/projects/{id}/issues`,
    `/issues/{id}` and `/organizations/{id}/issues/KEY-1` all run in the
    owning organization, with matching MDC tenant and user;
  - a write runs in the tenant;
  - a stranger's 404 and `/me` have no tenant;
  - nothing leaks into the next request on the same thread, even after a
    failing request (409) or an invalid token.
- Mutation testing killed 6 of 6 mutants:
  - no cleanup in the filter;
  - denials also setting the tenant;
  - `getForMember` not setting it;
  - no MDC entry;
  - `user_id` not removed;
  - a second tenant silently overwriting the first.
