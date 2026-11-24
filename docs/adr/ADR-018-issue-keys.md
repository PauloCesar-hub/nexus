# ADR-018 - Human issue keys: per-project counter in the same transaction

**Status:** Accepted
**Date:** 2026-11-23

## Context

ROADMAP 2.7: issues were only addressable by UUID. People need keys like
`NEXUS-123`: a per-project sequence. The hard part is concurrency.

| Option | Problem |
|---|---|
| `SELECT max(number) + 1` | classic race: concurrent creations read the same max |
| one Postgres SEQUENCE per project | a DB object per project; gaps on every rollback |
| **counter column + `UPDATE ... RETURNING` in the insert's transaction** | chosen |

## Decision

- `projects.next_issue_number` (V10). Creating an issue takes its number with
  one atomic statement - `UPDATE projects SET next_issue_number =
  next_issue_number + 1 WHERE id = ? RETURNING next_issue_number - 1` - in
  the SAME transaction as the INSERT (`ProjectIssueKeys.takeNextNumber` is
  `Propagation.MANDATORY`). The row lock serialises creations of one project
  only; a rollback (validation error, anything) returns the number, so
  failed creations leave no gap.
- The counter belongs to the project context and is reached through its
  application service (rule R6). It is not mapped on the `Project` entity, so
  no stale copy can exist.
- `issues.number` NOT NULL, `UNIQUE (project_id, number)` as a safety net and
  lookup index. V10 numbers existing issues per project in creation order
  and sets each counter to max + 1.
- Key = `<PROJECT_KEY>-<number>`, in every issue response and
  `CreateIssueResponse`. **Project keys are immutable** (no endpoint changes
  them): renaming would break every key already quoted in chats, commits and
  documents.
- Trashed issues keep their number; numbers are never reused.
- `GET /organizations/{orgId}/issues/{key}` (case-insensitive): not a member,
  unknown project key, unknown number, PRIVATE project and trashed issue are
  all the same 404; a malformed key is 400.

## Verification

- `IssueKeysIntegrationTest`: per-project sequences, keys in create/get/list,
  failed creations (blank title, bad priority) burn no number, trashed numbers
  not reused, lookup + uniform 404s, and V10's backfill run for real with
  Flyway (V9 data -> numbers 1..3 by creation date, counters max + 1).
- `IssueNumberConcurrencyIntegrationTest`: 10 simultaneous creations in one
  project, 5 rounds: numbers exactly 1..10, all 201.
- Mutation: the naive `max + 1` failed all 5 rounds - the unique constraint
  caught the duplicates, as a 500.
