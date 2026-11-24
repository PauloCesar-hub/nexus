# ADR-015 - Issue workflow, editing and single assignee

**Status:** Accepted
**Date:** 2026-11-23
**Decided by:** project owner (options A + A); design by review.

## Context

ROADMAP 2.4: issues could only change status, to ANY status. Title,
description, priority and assignee could not be edited. The schema had two
assignee mechanisms (`issues.assignee_id`, used, and `issue_assignees`, never
used).

The owner was offered a "most complete" option (per-project configurable
workflows, multiple assignees) and chose the option that covers real use with
high quality now while keeping evolution points isolated.

## Decision

1. **Fixed workflow** in one domain class, `IssueStatusTransitions`:

   | from        | to                                   |
   |-------------|--------------------------------------|
   | BACKLOG     | TODO, IN_PROGRESS, CANCELLED         |
   | TODO        | BACKLOG, IN_PROGRESS, CANCELLED      |
   | IN_PROGRESS | TODO, IN_REVIEW, DONE, CANCELLED     |
   | IN_REVIEW   | IN_PROGRESS, DONE, CANCELLED         |
   | DONE        | TODO, IN_PROGRESS (reopen)           |
   | CANCELLED   | BACKLOG (restore)                    |

   A forbidden move is `409 invalid_transition` with `currentStatus` and the
   `allowed` targets. The rule is judged against the status **at the client's
   version**: a stale version is a conflict before anything else, and the
   version-conditioned UPDATE guarantees nobody changed it in between.
   Per-project workflows later = only the table's source changes.
2. **Editing**: `PATCH /issues/{id}` (partial title/description/priority;
   empty description clears it; a no-op keeps the version) and
   `PUT /issues/{id}/assignee` (null = unassign). Every edit is a
   version-conditioned UPDATE (ADR-002); events `IssueUpdated`,
   `IssueAssigned`, `IssueStatusChanged` (now with old status and actor).
3. **Single assignee** in `issues.assignee_id`; `issue_assignees` dropped
   (V7, ADR-006). The assignee must be able to see the project
   (`400 invalid_assignee`).
4. **Reconciliation**: an issue never stays assigned to someone who can no
   longer see its project. On leaving the organization, being removed from a
   project, or a project turning PRIVATE, `AssigneeReconciliation` re-asks
   `ProjectAccessService.canSee` (the single visibility rule) and unassigns
   with one bulk UPDATE that **bumps the version** (so a concurrent editor
   gets a conflict). It is a system operation with no client version, marked
   `@SystemBulkUpdate(reason = ...)`; the ADR-002 architecture rule now
   requires the bump always and allows skipping the version CHECK only with
   that annotation. Project events it consumes became integration events
   (`project.application.event`).

## Found while building it

- **Exceptions across `@Transactional` boundaries poison the transaction.**
  `canSee` first caught `OrganizationAccessDeniedException` thrown by another
  transactional bean; that marked the surrounding transaction rollback-only,
  and the unassignment was silently rolled back at commit
  (`UnexpectedRollbackException`). The visibility rule is now one
  exception-free boolean (`isVisibleTo`) used by both `getForMember` and
  `canSee`.

## Verification

- `IssueStatusTransitionsTest`: all 36 pairs vs. the approved table, no
  dead-end or unreachable status.
- `IssueEditingIntegrationTest` (11): workflow 409 body, full lifecycle,
  partial edits/no-op/validation/stale version, assignee must see the
  project, the three reconciliation triggers, no false unassignment for an
  organization-wide project, tenant 404 + untouched row, table dropped.
- `IssueStatusConcurrencyIntegrationTest`: details edits and status changes
  racing on one version -> exactly one winner.
- Mutations: reconciliation disabled -> 3 tests fail; assignee check removed
  -> 1 fails; version predicate removed from the details UPDATE -> the
  ArchUnit rule fails (static, before any DB test).
