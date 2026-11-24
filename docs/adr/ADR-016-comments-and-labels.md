# ADR-016 - Comments and labels

**Status:** Accepted
**Date:** 2026-11-23

## Context

ROADMAP 2.5: `issue_comments`, `issue_labels` and `issue_label_assignments`
existed with no code. Gaps found in the schema: comments had no `version`
although an author edits while a moderator may delete; label names were
unique case-SENSITIVELY ("Bug" and "bug" could coexist); colours were not
validated.

## Decision

**Comments** (`/issues/{id}/comments`)
- Anyone who can see the issue reads and writes. Only the **author** edits
  (managers never rewrite someone's words); the author or a project manager
  (`project.manage`, moderation) deletes. 403 for the rest.
- Edits are version-conditioned UPDATEs (V8 adds `version`, ADR-002);
  `409 version_conflict` with the comment's current version.
- **Plain text**, stored and returned verbatim, max 10 000 chars. The API
  never renders or sanitises it; clients MUST display it as text (escape
  it) - otherwise a comment is stored XSS.
- Keyset listing, oldest first (`idx_issue_comments_issue_created`); authors
  batch-loaded through `UserDirectory`.

**Labels** (`/projects/{id}/labels`, `/issues/{id}/labels/{labelId}`)
- Project-scoped. Managers create/rename/recolour/delete; anyone who can see
  an issue applies or removes labels.
- Names unique per project **case-insensitively** (unique index on
  `lower(name)`), `409 label_name_taken`; colours `#RRGGBB`, normalised to
  upper case, also enforced by a CHECK constraint.
- Applying/removing is **idempotent set membership**, no version: two people
  adding different labels never conflict, and the same label added twice at
  the same instant is absorbed by `INSERT ... ON CONFLICT DO NOTHING`.
- A label id from another project is `404 label_not_found`.
- Issue responses (single and listings) include `labels`, loaded in ONE query
  per page.
- Label rename races are last-writer-wins (no invariant at stake).

## Verification

- `CommentsAndLabelsIntegrationTest` (10): pagination + author names,
  verbatim HTML body, author-only edit (owner too gets 403), version
  conflict, author/manager delete, validation and comment-issue scoping,
  private-project invisibility, case-insensitive names + colour
  normalisation + 403 for members, idempotent apply/remove shown in single
  and listed issues, foreign label 404 and cascade on delete, same statement
  count for 3 and 15 labelled issues.
- `LabelConcurrencyIntegrationTest`: 10 simultaneous attaches of the same
  label, 5 rounds: all 204, exactly one row.
- Mutations: author check removed (fails), ON CONFLICT removed (idempotency
  test + all 5 concurrency rounds fail), per-issue label loading (N+1 test
  fails).
