# ADR-012 - Listings use keyset (cursor) pagination

**Status:** Accepted
**Date:** 2026-11-23

## Context

ROADMAP 2.1: no listing existed. Issue lists are long and change constantly
(created, re-prioritised, moved between statuses by many users at once).

Offset pagination (`?page=3&size=20` -> `OFFSET 40`) has two real problems
here: rows inserted/removed while a user pages make items **repeat or
disappear** between pages, and `OFFSET n` makes the database read and throw
away `n` rows - deep pages get linearly slower.

## Decision

**Keyset pagination with an opaque cursor**, one contract for every listing:

- Request: `?limit=` (1-100, default 20) and `?cursor=` (from the previous
  page). Response: `{"items": [...], "nextCursor": "..." | null}`.
- **No total count**: `count(*)` on a large, busy table can cost more than
  the page; add a separate endpoint if a UI ever truly needs it.
- Order: a timestamp plus `id` as tie-breaker (timestamps are not unique).
  Issues: `sort=-createdAt` (default) | `createdAt` | `-updatedAt` | `updatedAt`;
  filters `status`, `priority` (repeatable), `assigneeId`. Projects and "my
  organizations": newest first.
- Cursor = base64url(`v1|fingerprint|epochMicros|uuid`). The fingerprint
  hashes scope + sort + filters: reusing a cursor with different ones is
  `400 invalid_cursor`, never a silently wrong page. Not signed: a forged
  cursor only moves the start inside an already tenant-scoped query.
- Fetch `limit + 1` rows: the extra one only says whether a next page exists.
- SQL: row-value comparison `(ts, id) < (:ts, :id)` (Hibernate renders it
  as-is), served by composite indexes `(owner, ts, id)` added in V3; the old
  single-column owner indexes became redundant prefixes and were dropped.
  "My organizations" filters through `idx_org_members_user` (a user has few
  organizations, so no extra index).
- Tenancy unchanged: listing a project/organization the caller cannot see is
  the same 404 as a nonexistent one.

## Verification (`ListingIntegrationTest`, `PaginationTest`)

- 25 issues walked in pages of 10: 10/10/5, newest first, each exactly once.
- Creating 3 issues between page 1 and page 2: no duplicates, no skips.
- 7 rows with identical `created_at`, pages of 2: all returned once.
  Mutation test - dropping the `id` tie-break - makes this test fail.
- Prepared-statement count is identical for `limit=5` and `limit=50` (no N+1).
- The SQL Hibernate actually generated, EXPLAINed with real binds:
  `Index Scan Backward using idx_issues_project_created`, the row comparison
  inside `Index Cond`, no `Sort` node.
- Wrong sort/filter with a cursor, garbage cursor, bad limit/sort/status -> 400.

## Consequences

- No "jump to page 7": clients walk forward. Fine for API and infinite-scroll
  UIs; a numbered-pages UI would need a different design.
- Adding a sort order means adding a composite index and its EXPLAIN test.
- New listings reuse `shared.application.pagination.Pagination`,
  `shared.infrastructure.persistence.KeysetJpql` and `PageResponse`.
