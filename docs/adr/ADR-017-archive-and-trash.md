# ADR-017 - Archive projects, trash issues: nothing a normal API call does is irreversible

**Status:** Accepted
**Date:** 2026-11-23
**Decided by:** project owner (A + A).

## Context

ROADMAP 2.6: nothing could be deleted. Hard deletes would cascade through
issues, comments and labels with no way back, and would erase history the
audit log (Phase 4) is meant to keep.

## Decision

**Projects are archived, never deleted** (`archived_at`, V9).
- `POST /projects/{id}/archive` and `/restore`, project managers only.
- Archived projects disappear from `GET /organizations/{id}/projects`
  (`?archived=true` lists them) but stay readable, issues included.
- **Content is frozen**: every content write - create/edit/status/assign
  issue, trash/restore issue, add/edit/delete comment, create/rename/delete
  label, attach/detach label - is `409 project_archived`. Access governance
  (project members, visibility, archive/restore) stays possible.
- Enforced in two central methods, `ProjectAccessService.requireWritable` /
  `requireActive` and `IssueAccessService.getForWrite`; reads keep
  `getForMember`. A shared `StateConflictException(code, message)` maps
  state conflicts to 409 once, for every context.

**Issues go to a trash** (`deleted_at`, `deleted_by`, V9).
- Lifecycle stays in the workflow (`CANCELLED`, `DONE`); the trash is for
  mistakes and spam, project managers only.
- `DELETE /issues/{id}?expectedVersion=N` - version-conditioned, so a manager
  never trashes an issue someone just changed, and in-flight edits conflict.
- A trashed issue is the **same 404 as a nonexistent one, for everyone**,
  and leaves every listing. Managers see `GET /projects/{id}/issues/trash`
  and `POST /issues/{id}/restore` (version-checked).
- Automatic purge after N days is deferred to data retention (Phase 12).

## Verification (`ArchiveAndTrashIntegrationTest`)

- Archived project hidden by default, listed with `?archived=true`, readable.
- All 13 content writes on an archived project -> 409 `project_archived`,
  and a snapshot of issues/comments/labels/assignments is byte-identical
  afterwards. Membership and visibility changes still work. Restore makes it
  writable; MEMBER cannot archive (403).
- Trashed issue: identical 404 for owner and member, gone from the listing,
  edits and comments 404; trash listing manager-only (403); restore
  version-checked; MEMBER cannot trash; a stale version never trashes.
- Mutations: edit path using `getForMember` instead of `getForWrite`
  (archived edit returned 200 -> caught), listing without the trash filter,
  access without the trash filter - each fails a test.
