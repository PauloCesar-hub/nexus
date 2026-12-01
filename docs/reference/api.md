# API guide

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## API reference

Base URL `http://localhost:8080`. Bodies are JSON. Protected endpoints require
`Authorization: Bearer <accessToken>`.

### Authentication and account

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `POST` | `/auth/register` | public | Create an account → `201` |
| `POST` | `/auth/login` | public | Access + refresh pair (`429` when throttled) |
| `POST` | `/auth/refresh` | public | Rotate the refresh token, new pair |
| `POST` | `/auth/logout` | public | Revoke the token's family → `204` |
| `POST` | `/auth/verify-email` | public | Consume a verification token → `204` |
| `POST` | `/auth/password/forgot` | public | Request a reset link (always `202`) |
| `POST` | `/auth/password/reset` | public | Consume a reset token → `204` |
| `GET` | `/me` | bearer | Current profile |
| `POST` | `/me/verify-email/resend` | bearer | New verification link (`202`) |
| `POST` | `/me/password` | bearer | Change password → `204` |
| `POST` | `/me/deactivate` | bearer | Deactivate account → `204` |

### Organizations

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `POST` | `/organizations` | authenticated | Create; caller becomes OWNER |
| `GET` | `/organizations` | authenticated | Paginated list of your organizations |
| `GET` | `/organizations/{id}` | member | Read one |
| `GET` | `/organizations/{id}/members` | `member.read` | Paginated members |
| `POST` | `/organizations/{id}/members` | `member.manage` (+`owner.manage` for OWNER) | Add by e-mail |
| `PATCH` | `/organizations/{id}/members/{userId}` | `member.manage` (+`owner.manage`) | Change role |
| `DELETE` | `/organizations/{id}/members/{userId}` | `member.manage`, or self | Remove / leave |
| `GET` | `/organizations/{id}/issue-overview` | member | Issue totals, yours and recent ones, over the projects you can see (ADR-069) |
| `GET` | `/organizations/{id}/incidents?unresolvedOnly=` | member | Incidents, newest first, over the projects you can see |
| `GET` | `/organizations/{id}/incident-overview` | member | Unresolved incidents, over the projects you can see |
| `GET` | `/organizations/{id}/deployment-overview` | member | Latest deployments, over the projects you can see |
| `GET` | `/organizations/{id}/audit-events` | `audit.read` | The trail, newest first |

### Projects

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `POST` | `/projects` | `project.create` | Create (PRIVATE by default) |
| `GET` | `/projects/{id}` | visibility | Read |
| `GET` | `/organizations/{id}/projects` | member | List (`?archived=true` for archived, `?q=` searches name and key) |
| `PATCH` | `/projects/{id}/visibility` | `project.manage` | `ORGANIZATION` / `PRIVATE` |
| `GET` | `/projects/{id}/members` | visibility | Paginated members |
| `POST` | `/projects/{id}/members` | `project.manage` | Add an org member by e-mail |
| `DELETE` | `/projects/{id}/members/{userId}` | `project.manage`, or self | Remove / leave |
| `POST` | `/projects/{id}/archive` | `project.manage` | Make read-only |
| `POST` | `/projects/{id}/restore` | `project.manage` | Restore |

### Issues

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `POST` | `/issues` | visibility, not archived | Create |
| `GET` | `/issues/{id}` | visibility | Read |
| `GET` | `/organizations/{orgId}/issues/{key}` | visibility | Read as `ENG-42` |
| `PATCH` | `/issues/{id}` | visibility, not archived | Edit title/description/priority |
| `PATCH` | `/issues/{id}/status` | visibility, not archived | Workflow move (`expectedVersion`) |
| `PUT` | `/issues/{id}/assignee` | visibility, not archived | Assign / unassign |
| `DELETE` | `/issues/{id}?expectedVersion=` | `project.manage` | Trash |
| `POST` | `/issues/{id}/restore` | `project.manage` | Restore from trash |
| `GET` | `/projects/{id}/issues` | visibility | Filter, sort, page |
| `GET` | `/projects/{id}/issues/trash` | `project.manage` | Paginated trash |

### Comments and labels

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `GET` | `/issues/{id}/comments` | visibility | Paginated comments |
| `POST` | `/issues/{id}/comments` | visibility, not archived | Add |
| `PATCH` | `/issues/{id}/comments/{commentId}` | author, `expectedVersion` | Edit |
| `DELETE` | `/issues/{id}/comments/{commentId}` | author or `project.manage` | Delete |
| `GET` | `/projects/{id}/labels` | visibility | List |
| `POST` | `/projects/{id}/labels` | `project.manage` | Create |
| `PATCH` | `/projects/{id}/labels/{labelId}` | `project.manage` | Rename / recolour |
| `DELETE` | `/projects/{id}/labels/{labelId}` | `project.manage` | Delete |
| `POST` | `/issues/{id}/labels/{labelId}` | visibility | Attach (idempotent) |
| `DELETE` | `/issues/{id}/labels/{labelId}` | visibility | Detach (idempotent) |

### Environments and deployments

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `GET` | `/projects/{id}/environments?includeArchived=` | visibility | List, by name (at most 50: not paginated) |
| `GET` | `/projects/{id}/environments/{envId}` | visibility | Read |
| `POST` | `/projects/{id}/environments` | `project.manage`, not archived | Create (`name` slug, `tier`) |
| `PATCH` | `/projects/{id}/environments/{envId}` | `project.manage`, `expectedVersion` | Rename / change tier |
| `POST` | `/projects/{id}/environments/{envId}/archive` \| `/restore` | `project.manage` | Idempotent |
| `POST` | `/projects/{id}/environments/{envId}/deployments` | write; `project.manage` for PRODUCTION | Request (`202`, QUEUED). Honours `Idempotency-Key` |
| `GET` | `/projects/{id}/environments/{envId}/deployments` | visibility | History, newest first, keyset-paginated |
| `GET` | `/projects/{id}/deployments/{deploymentId}` | visibility | Status, steps, timeline |
| `POST` | `/projects/{id}/deployments/{deploymentId}/cancel` | requester or `project.manage` | Stop tracking an in-flight deployment |

### Incidents and alert rules

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `POST` | `/projects/{id}/incidents` | write | Open (`INCIDENT-n` per organization; severity SEV1–SEV4) |
| `GET` | `/projects/{id}/incidents?unresolvedOnly=` | visibility | Newest first, keyset-paginated |
| `GET` | `/projects/{id}/incidents/{incidentId}` | visibility | Detail + `allowedTransitions` |
| `POST` | `/projects/{id}/incidents/{incidentId}/status` | write, `expectedVersion` | Workflow move |
| `POST` | `/projects/{id}/incidents/{incidentId}/notes` | write | Plain-text note on the timeline |
| `GET` | `/projects/{id}/incidents/{incidentId}/timeline` | visibility | Opened, status changes, notes; paginated |
| `POST` | `/projects/{id}/alert-rules` | `project.manage` | `metric` `GT`/`GTE`/`LT`/`LTE` `threshold` → `severity` |
| `GET` | `/projects/{id}/alert-rules` | visibility | List (at most 100: not paginated) |
| `POST` | `/projects/{id}/alert-rules/{ruleId}/disable` | `project.manage` | Disable (idempotent) |
| `POST` | `/projects/{id}/metric-samples` | write | Push a sample; opens incidents for breached rules |

### Teams

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `POST` | `/organizations/{id}/teams` | `team.manage` | Create (`slug` unique per organization) |
| `GET` | `/organizations/{id}/teams` | member | Oldest first, keyset-paginated |
| `GET` | `/organizations/{id}/teams/{teamId}` | member | Read |
| `PATCH` | `/organizations/{id}/teams/{teamId}` | `team.manage`, `expectedVersion` | Rename / describe |
| `POST` | `/organizations/{id}/teams/{teamId}/archive` \| `/restore` | `team.manage` | Idempotent |
| `GET` | `/organizations/{id}/teams/{teamId}/members` | member | Members (at most 200: not paginated) |
| `PUT` | `/organizations/{id}/teams/{teamId}/members/{userId}` | `team.manage` | Add an org member (`201` added, `204` already) |
| `DELETE` | `/organizations/{id}/teams/{teamId}/members/{userId}` | `team.manage` | Remove (idempotent) |

### Automations

| Method | Path | Permission | Purpose |
|---|---|---|---|
| `POST` | `/projects/{id}/automations` | `project.manage` | Trigger + conditions + action |
| `GET` | `/projects/{id}/automations` | visibility | List (at most 50: not paginated) |
| `POST` | `/projects/{id}/automations/{automationId}/enable` \| `/disable` | `project.manage` | Idempotent |
| `GET` | `/projects/{id}/automations/{automationId}/runs` | visibility | DONE / SKIPPED with reason, newest first |

### Notifications

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `GET` | `/me/notifications?unread=true` | bearer | Your inbox, newest first, keyset-paginated |
| `GET` | `/me/notifications/unread-count` | bearer | `{ "unread": 3 }` |
| `POST` | `/me/notifications/{id}/read` | bearer | Mark one read → `204` |
| `POST` | `/me/notifications/read-all` | bearer | `{ "marked": 12 }` |

### Platform

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `GET` | `/actuator/health` | public | Overall health |
| `GET` | `/actuator/health/liveness` | public | Liveness probe |
| `GET` | `/actuator/health/readiness` | public | Readiness (includes DB) |

No other actuator endpoint is exposed.



## Errors, pagination and concurrency

### Error contract

Every error body is produced by `shared.interfaces.rest.ProblemResponse`:

```json
{
  "timestamp": "2026-11-24T13:00:00Z",
  "status": 409,
  "error": "version_conflict",
  "message": "This issue was modified by someone else since you last read it.",
  "currentVersion": 7
}
```

Validation failures add a deterministic, **sorted** list:

```json
{
  "timestamp": "2026-11-24T13:00:00Z",
  "status": 400,
  "error": "validation_failed",
  "message": "Request validation failed.",
  "fieldErrors": [
    {"field": "email", "code": "NotBlank", "message": "must not be blank"}
  ]
}
```

Clients key on the stable `error` code, never on the prose. Messages are always
English, independent of server locale or `Accept-Language`.

```mermaid
flowchart TB
    ex(["exception thrown"]) --> l1["1 · FrameworkExceptionHandler<br/>HIGHEST_PRECEDENCE<br/>Spring MVC + bean validation"]
    l1 -->|"not a framework exception"| l2["2 · module advice<br/>HIGHEST_PRECEDENCE + 10<br/>assignableTypes = that controller"]
    l2 -->|"not a domain exception"| l3["3 · GlobalExceptionHandler<br/>LOWEST_PRECEDENCE"]
    l1 --> r1["400 / 404 / 405 / 406 / 415<br/>validation_failed"]
    l2 --> r2["domain codes: 403, 404, 409, 422, 429"]
    l3 --> r3["DomainValidationException → 400<br/>StateConflict → 409<br/>everything else → 500 internal_error"]
```

| Status | When |
|---|---|
| `400` | Validation, malformed JSON, bad parameter, invalid cursor, domain rule |
| `401` | Missing/invalid/expired token, invalid credentials, invalid refresh token |
| `403` | Visible resource, role may not do it (`forbidden`) |
| `404` | Does not exist **or** is not visible — same body by design |
| `405` / `406` / `415` | Method, representation, content type |
| `409` | Duplicate, version conflict, invalid transition, archived project, last/sole owner, deployment in progress |
| `422` | Idempotency key reused with a different request |
| `429` | `rate_limited` (per IP, per user or per tenant) or `too_many_attempts` (per account), all with `Retry-After` |
| `503` | `database_unavailable` (pool exhausted / DB down) or `idempotency_unavailable` |
| `500` | Unexpected — generic body; details only in server logs |

Codes in use: `validation_failed`, `malformed_body`, `malformed_request`,
`invalid_parameter`, `missing_parameter`, `invalid_request`, `invalid_password`,
`invalid_current_password`, `invalid_credentials`, `invalid_refresh_token`,
`invalid_token`, `unauthenticated`, `forbidden`, `invalid_cursor`, `not_found`,
`slug_already_in_use`, `email_already_in_use`, `email_already_verified`,
`project_key_already_in_use`, `already_member`, `already_project_member`,
`last_owner`, `sole_owner`, `version_conflict`, `invalid_transition`,
`invalid_assignee`, `project_archived`, `concurrent_update`,
`label_name_taken`, `organization_not_found`, `project_not_found`,
`issue_not_found`, `member_not_found`, `comment_not_found`, `label_not_found`,
`user_not_found`, `notification_not_found`, `environment_not_found`,
`environment_name_taken`, `environment_archived`,
`environment_limit_reached`, `deployment_not_found`,
`deployment_in_progress`, `deployment_finished`, `incident_not_found`, `alert_rule_not_found`,
`alert_rule_limit_reached`, `team_not_found`, `team_slug_taken`,
`team_archived`, `team_member_limit_reached`, `automation_not_found`,
`automation_limit_reached`, `invalid_idempotency_key`,
`idempotency_key_reused`, `idempotency_request_in_progress`,
`idempotency_unavailable`, `request_too_large`, `rate_limited`,
`too_many_attempts`, `database_unavailable`, `not_acceptable`,
`unsupported_media_type`, `method_not_allowed`, `bad_request`, `internal_error`.

### Keyset pagination

```mermaid
flowchart LR
    req["GET …?sort=-createdAt&status=TODO"] --> fp["fingerprint = SHA-256(sort, filters, scope)"]
    fp --> cur["cursor = base64url(v1|fingerprint|epochMicros|uuid)"]
    cur --> q["WHERE (ts, id) < (?, ?)<br/>ORDER BY ts DESC, id DESC<br/>LIMIT n+1"]
    q --> page["{ items, nextCursor }"]
    page -->|"same filters + nextCursor"| req
    cur -.->|"different filters"| err["400 invalid_cursor"]
```

- Default page size 20, maximum 100; `OFFSET` is never used.
- Composite `(owner, timestamp, id)` indexes; `ListingIntegrationTest` asserts
  the index is used and that no `Sort` appears (EXPLAIN, on realistic volume
  with fresh statistics).
- Issue sorts: `createdAt`, `-createdAt` (default), `updatedAt`, `-updatedAt`.
  Issue filters: repeatable `status`, repeatable `priority`, `assigneeId`.
- Audit, notifications, comment/timeline and run listings are newest first.
  Bounded collections (environments, alert rules, automations, team members,
  labels) are not paginated on purpose.

### Concurrency

| Problem | Solution |
|---|---|
| Two editors overwrite each other | `UPDATE … WHERE id = ? AND version = ?`, `409 version_conflict` + real version |
| Duplicate registration race | `saveAndFlush` + translate **only** the specific `uq_*` violation (SQLState 23505) |
| Two people demote the last OWNER | Organization row lock + permission re-check under the lock |
| Two issues created at once | Atomic counter `UPDATE … RETURNING`, same transaction as the insert |
| Two samples breach the same rule | Rule row lock + `uq_incidents_unresolved_rule` |
| Two deployments to one environment | Partial unique index on in-flight deployments + `409 deployment_in_progress` |
| A cancel races a deployment step | Status-conditioned `UPDATE`; exactly one wins |
| Concurrent label attach | `ON CONFLICT DO NOTHING` (idempotent set semantics) |
| Assignee lost access | Outbox event → reconciliation re-asks `canSee`, bulk update bumps `version` |
| Duplicate event delivery | `processed_events` inserted in the consumer's transaction |
| Retried HTTP mutation | `Idempotency-Key` reservation + stored response |

`architecture.OptimisticLockingArchitectureTest` forbids load-modify-save on
`Issue` and requires every `@Modifying` issue query to check **and** bump
`version`, so this cannot regress.
