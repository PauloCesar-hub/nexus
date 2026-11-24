# ADR-034 - Cached authorization lookups: reads may lag, writes never do

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 6.4: cache the organization membership lookups and document the
trade-off between staleness and revocation. Every protected read asks "is this
person a member, and with which permissions?":
- every issue and project request;
- every realtime message, per subscriber (ADR-031).

Caching the answer saves queries. The cost is that a removed member or a
demoted admin can keep an answer they no longer deserve for as long as the
cache holds it.

## Decision

### What is cached
- **Organization membership and its permission codes,** loaded in **one**
  query (`permissionsOfMember`: member, role, permissions). Before, membership
  and each permission check were separate queries.
  - The value is empty (not a member) or a set of codes.
  - The key is `(organizationId, userId)`.
  - TTL: 10 s. "Not a member": 2 s.
- Served through `OrganizationAccessService.isMember`, `hasPermission`,
  `getForMember` and `requirePermission`.
- **Project memberships are NOT cached, on purpose.** V19 removes them **in
  cascade** when someone leaves the organization. A per-project cache entry
  would survive that cascade, and re-open exactly the "left, came back,
  kept the old private access" hole V19 closed.

### The trade-off, made explicit
1. **Writes are authoritative.** The cache is used **only in a read-only
   transaction**, or when there is none. Every request that writes runs in a
   read-write transaction and gets the database's answer. That includes
   requests with an `Idempotency-Key`, which run as one read-write
   transaction (ADR-028).
   - **A stale entry can never authorize a write.**
   - The test proves it: the membership row is deleted behind the cache's
     back, then a write is attempted, and the write gets 404.
2. **Every membership change invalidates immediately:** join, role change, and
   leave/removal (`membershipChanged`). The eviction happens now, again after
   commit, and on the other instances via Redis (ADR-033).
   - Removal, demotion and joining are effective **on the very next
     request**, including permission-checked reads (the audit trail) and
     realtime pushes.
3. **The TTL is the ceiling when an invalidation is lost**, for example a
   missed cross-instance broadcast. In that case **reads** can lag by **up to
   10 s** (2 s for "not a member"). That is the documented worst case: a
   removed member could still read for at most 10 s, but could never change
   anything.

## Measured (local, Testcontainers Postgres)
| `GET /issues/{id}` | statements |
|---|---|
| no caches (cold) | 5 |
| project facts cached (6.3) | 4 |
| + membership cached (6.4) | **3** |

## Rejected alternatives
- **Long TTL with invalidation only.** Correct while invalidations arrive,
  but a single lost broadcast would grant reads for minutes.
- **Caching for writes too.** That saves one more query per write, at the cost
  of letting a removed member write during the window. Not worth it.
- **Caching project memberships.** See V19 above.

## Verification
- `AuthorizationCacheIntegrationTest` (4 tests) covers:
  - removal revokes reads on the next request;
  - demotion turns a permission-checked read (`audit.read`) into 403 at once;
  - joining replaces a cached "not a member" at once;
  - **a lost invalidation:** a read may lag within the TTL, but **writes are
    refused immediately** and nothing is written.
- `ProjectFactsCacheIntegrationTest` covers the measured 5 → 3 statements.
- The organization unit tests, RBAC, tenant isolation and project visibility
  suites all pass unchanged.
- Mutation testing killed 4 of 4 mutants: no invalidation on removal, on role
  change or on join, and writes using the cache.
