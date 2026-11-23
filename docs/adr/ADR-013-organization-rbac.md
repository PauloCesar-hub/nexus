# ADR-013 - Organization RBAC: explicit application-layer guard, DB-seeded matrix

**Status:** Accepted
**Date:** 2026-11-23

## Context

ROADMAP 2.2. `roles` (OWNER/ADMIN/MEMBER), `permissions` and
`role_permissions` existed since V1, but no permission was seeded and every
check in the code was "is a member" - a MEMBER could do everything an OWNER
could.

## Decisions

1. **Explicit guard in the application layer**, not annotations:
   `OrganizationAccessService.requirePermission(orgId, userId, permission)`.
   No Spring Security in the project (ADR-005); explicit calls are testable
   without AOP and keep the order that protects tenants.
2. **404 vs 403.** Not a member (or no such organization) -> 404, identical
   to today (no existence leak). Member whose role lacks the permission ->
   **403 `forbidden`**: they can already see the organization, so nothing
   leaks. `shared.security.ForbiddenException` is mapped once globally;
   contexts subclass it.
3. **Permissions are an enum in code, the role -> permission matrix is data**
   (`role_permissions`, seeded in V4). The enum lives in
   `organization.application.service` because other contexts use it
   (architecture rule R6), and the domain repository takes the code string
   (rule R2). One SQL round trip checks member -> role -> permission.
   `RbacIntegrationTest` pins the matrix and keeps enum and data in sync.
4. **Matrix:**

   | permission       | OWNER | ADMIN | MEMBER |
   |------------------|:-----:|:-----:|:------:|
   | `member.read`    |   x   |   x   |   x    |
   | `project.create` |   x   |   x   |        |
   | `member.manage`  |   x   |   x   |        |
   | `owner.manage`   |   x   |       |        |

5. **Issue permissions are deferred to ROADMAP 2.3** (project visibility):
   today every role may write issues, so a check would distinguish nobody.

## Member management (ROADMAP 2.2, second PR)

- Add an existing user by email; change role; remove; leave (self-removal).
- ADMIN manages MEMBER/ADMIN only; anything involving OWNER needs
  `owner.manage`.
- **The organization always keeps at least one OWNER.** Two owners demoting
  each other at the same time would each see "another owner exists" and leave
  zero. Every membership change therefore locks the organization row
  (`SELECT ... FOR UPDATE`) before counting owners - changes to one
  organization's membership are serialised. Proven with a concurrent test.
- Adding by email tells an org admin whether an email is registered. Accepted
  (same tradeoff as register's 409): only members with `member.manage` can
  probe, and it needs rate limiting later (ROADMAP Phase 7).

## Consequences

- Every new organization-scoped write must call `requirePermission` with the
  right permission; reads keep `getForMember`.
- Changing the matrix is a migration + this ADR + `RbacIntegrationTest`.

## Verification (member management PR)

- `OrganizationMembersIntegrationTest`: owner adds/lists; MEMBER reads but
  cannot manage (403); ADMIN manages MEMBER/ADMIN but never OWNER (403 for
  grant, demote, remove, add-as-owner); sole owner cannot leave or be demoted
  (409 `last_owner`); with two owners one may leave and then gets the
  stranger 404; unknown email 404 `user_not_found`, duplicate 409
  `already_member`, non-member target 404 `member_not_found`; strangers get
  the byte-identical 404; member listing uses the same statement count for 3
  and 13 members (users and roles batch-loaded).
- `OwnerInvariantConcurrencyIntegrationTest`: two owners demote each other at
  the same instant, 10 rounds: always exactly one OWNER left. **Mutation
  test - removing the organization row lock - failed all 10 rounds with both
  requests answered 200 and zero owners left.**
