# ADR-029 - In-app notifications, the first broker consumer

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 5.4: in-app notifications for issue creation, assignment and status
changes, with e-mail later. This is the first real consumer of the event
pipeline:
- outbox (ADR-025);
- RabbitMQ (ADR-027);
- idempotency (ADR-028).

## Decision

### The `notification` context
- Table `notifications` (V21) holds:
  - the recipient and the tenant;
  - the type (`ISSUE_CREATED`, `ISSUE_ASSIGNED`, `ISSUE_STATUS_CHANGED`);
  - the issue and project ids, the actor and the source **event_id**;
  - `data` (ids and enums only, for example `{"from": "BACKLOG", "to": "IN_PROGRESS"}`);
  - `read_at`.
- **No titles or other user text** (same rule as ADR-024). The client fetches
  the issue, which also keeps the title current.

### Who is notified (`NotificationConsumer`)
| Event | Recipients |
|---|---|
| `IssueAssigned` | the new assignee |
| `IssueStatusChanged` | the assignee and the creator |
| `IssueCreated` | the people **explicitly added** to the project |

- **Never the person who did it.** That is the event's actor, or the replayed
  caller.
- **Access is checked at delivery** (`ProjectAccessService.canSee`).
  Delivery can be late (ADR-025). A creator who is blind to a project that
  later became private is not told about its activity.
- `MemberRemovedFromOrganization` **deletes** that person's notifications from
  that organization.
- Issue facts come from `IssueDirectory` and project members from
  `ProjectDirectory`. These are new system queries: no caller and no access
  check, so their users must check access per person, as this consumer does.

### Transport
- With messaging on, the `EventSubscription` `nexus.notifications` (binding
  `issue.IssueCreated`, `issue.IssueAssigned`, `issue.IssueStatusChanged` and
  `organization.MemberRemovedFromOrganization`) feeds the consumer from
  RabbitMQ: 5 attempts, a 10 s retry delay, then the DLQ.
- With messaging off, that subscription bean does not exist, and the outbox
  relay calls the same consumer locally. The "local OR remote" rule (ADR-027)
  makes the switch automatic.
- **Duplicates:** `processed_events` (ADR-028), with
  `uq_notifications_event_recipient` as a safety net.

### API (all on the caller's own notifications)

Listing, unread count and read updates check current project visibility.
Revoked grants take effect on the next request even with the relay paused.

| Route | Behaviour |
|---|---|
| `GET /me/notifications?unread=&limit=&cursor=` | newest first; keyset on `(created_at, id)` with index `idx_notifications_recipient_created`, checked by EXPLAIN |
| `GET /me/notifications/unread-count` | `{"unread": n}`, served by a partial index |
| `POST /me/notifications/{id}/read` | 204, idempotent. Someone else's id gets the same 404 body as an unknown one |
| `POST /me/notifications/read-all` | `{"marked": n}` |

## Consequences
- **E-mail.** Delivery is in-app only. An e-mail channel will be a second
  consumer, using the mail port (ADR-019) and a per-user preference.
- **No push.** Clients poll `unread-count`. Realtime belongs to Phase 6
  (WebSocket).
- **No retention policy yet.** Notifications are deleted on organization
  departure and with the user (`ON DELETE CASCADE`). A TTL for read ones is a
  later product decision.

## Verification
- `NotificationIntegrationTest` (relay path) covers:
  - assignment, with self-assignment silent;
  - status change notifies assignee and creator, but not the changer;
  - creation notifies explicit members;
  - members removed before delivery get nothing, and a creator blind to a
    now-private project gets nothing;
  - read is idempotent, and someone else's notification is a byte-identical
    404;
  - unread filter and count, read-all, and keyset pages without duplicates;
  - a duplicate event produces one notification;
  - leaving the organization deletes its notifications;
  - EXPLAIN uses the index with no Sort.
- `MessagingIntegrationTest` covers the broker path: an assignment arrives
  through the `nexus.notifications` queue, and `processed_events` shows
  `NotificationConsumer`.
- Mutation testing killed 5 of 5 mutants:
  - the actor notified;
  - no access check at delivery;
  - marking someone else's notification as read;
  - no cleanup on departure;
  - status changes notifying the assignee only.

  The "no access check at delivery" mutant survived at first: the removed
  member was no longer a candidate anyway. The blind-creator test closes that
  gap.
