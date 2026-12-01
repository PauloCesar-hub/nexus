# Event-driven core

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Event-driven core

Every state-changing action publishes an **integration event**
(`<context>.application.event`). Two `BEFORE_COMMIT` listeners consume it inside
the business transaction, and a relay delivers it to everyone else afterwards.

<p align="center">
  <img src="../assets/event-pipeline.svg" alt="One transaction writes the change, the audit row and the outbox row; the relay delivers to in-process consumers and to RabbitMQ" width="100%">
</p>

### The write path

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant S as Use case (@Transactional)
    participant P as ApplicationEventPublisher
    participant A as AuditRecorder<br/>BEFORE_COMMIT
    participant O as OutboxWriter<br/>BEFORE_COMMIT
    participant DB as PostgreSQL
    participant R as OutboxRelay

    C->>S: PATCH /issues/{id}/status
    S->>DB: UPDATE issues ... WHERE version = ?
    S->>P: publish IssueStatusChanged
    P->>A: same transaction
    A->>DB: INSERT audit_events (ids + enums only)
    P->>O: same transaction
    O->>DB: INSERT outbox_events (payload, tenant, actor)
    S->>DB: COMMIT — change, audit and outbox together
    Note over A: audit fails → the action fails ("no audit, no action")
    R->>DB: claim (FOR UPDATE SKIP LOCKED)
    R->>R: replay tenant + caller, run consumers
    R->>DB: mark published (one transaction per event)
```

Two guarantees, deliberately different:

| Guarantee | Mechanism | Consequence |
|---|---|---|
| **No crash window for the record** | audit + outbox written `BEFORE_COMMIT` | If the write fails, the action rolls back |
| **No lost reaction** | outbox row + at-least-once delivery | Retries, dead-letter state, no ordering promise |

Consumers **react**; they never own the workflow. Cross-context reactions are
`IntegrationEventConsumer`s fed by the relay or by RabbitMQ — never
`AFTER_COMMIT` listeners. A consumer's failure rolls back the "published" marker
too, so the event is retried.

### Audit trail

- **55 event types** (`AuditEventType`), covering identity, organization,
  projects, issues, collaboration, deployments, incidents, teams, automations
  and account security.
- **Metadata is identifiers and enums only.** Never titles, comment bodies,
  names or e-mails — an append-only log cannot honour an erasure request, so it
  must not hold anything one could ask to erase.
- **Append-only by trigger** (`V16`): `UPDATE`, `DELETE` and `TRUNCATE` are
  refused for every role, including the application's. Hash-chaining was
  considered and deferred: it serialises every write per tenant and still does
  not protect against a superuser — shipping the trail to write-once storage is
  the real answer.
- **Tenant**: the event's organization when it carries one, otherwise the
  request's `TenantContext`. Both present and different, or a tenant-scoped
  event with neither, is a bug and fails the action. Platform events
  (`USER_REGISTERED`, `LOGGED_IN`, …) have `tenant_id = NULL` and are visible
  through no organization's API.
- **`AuditCoverageArchitectureTest`** fails the build when an integration event
  has no mapping — adding an action without an audit record cannot merge
  silently.

```mermaid
pie showData
    title 55 audit event types by area
    "Identity" : 9
    "Organization" : 4
    "Project" : 6
    "Issue" : 7
    "Collaboration" : 8
    "Deployment" : 6
    "Incident" : 5
    "Team" : 6
    "Automation" : 4
```

<details>
<summary><b>All 58 audit event types</b></summary>

| Area | Types |
|---|---|
| Identity (platform, tenant `NULL`) | `USER_REGISTERED`, `LOGGED_IN`, `LOGGED_OUT`, `PASSWORD_CHANGED`, `PASSWORD_RESET`, `ACCOUNT_DEACTIVATED`, `EMAIL_VERIFIED`, `REFRESH_TOKEN_REUSE_DETECTED`, `EXTERNAL_ACCOUNT_PROVISIONED` |
| Organization | `ORGANIZATION_CREATED`, `MEMBER_ADDED`, `ROLE_CHANGED`, `MEMBER_REMOVED` |
| Project | `PROJECT_CREATED`, `PROJECT_VISIBILITY_CHANGED`, `PROJECT_MEMBER_ADDED`, `PROJECT_MEMBER_REMOVED`, `PROJECT_ARCHIVED`, `PROJECT_RESTORED`, `PROJECT_REPOSITORY_CHANGED` |
| Issue | `ISSUE_CREATED`, `ISSUE_IMPORTED`, `ISSUE_UPDATED`, `ISSUE_ASSIGNED`, `ISSUE_STATUS_CHANGED`, `ISSUE_TRASHED`, `ISSUE_RESTORED`, `ISSUE_UNASSIGNED_ON_ACCESS_LOSS` |
| Collaboration | `COMMENT_ADDED`, `COMMENT_EDITED`, `COMMENT_DELETED`, `LABEL_CREATED`, `LABEL_UPDATED`, `LABEL_DELETED`, `ISSUE_LABEL_ADDED`, `ISSUE_LABEL_REMOVED` |
| Deployment | `ENVIRONMENT_CREATED`, `ENVIRONMENT_UPDATED`, `ENVIRONMENT_ARCHIVED`, `ENVIRONMENT_RESTORED`, `DEPLOYMENT_REQUESTED`, `DEPLOYMENT_STATUS_CHANGED` |
| Incident | `INCIDENT_OPENED`, `INCIDENT_STATUS_CHANGED`, `INCIDENT_NOTE_ADDED`, `ALERT_RULE_CREATED`, `ALERT_RULE_DISABLED` |
| Team | `TEAM_CREATED`, `TEAM_UPDATED`, `TEAM_ARCHIVED`, `TEAM_RESTORED`, `TEAM_MEMBER_ADDED`, `TEAM_MEMBER_REMOVED` |
| Assistant | `ASSISTANT_QUESTION_ANSWERED` |
| Automation | `AUTOMATION_CREATED`, `AUTOMATION_ENABLED`, `AUTOMATION_DISABLED`, `AUTOMATION_RAN` |

Deliberately **not** recorded: failed logins (the transaction rolls back, and the
e-mail as typed is personal data) and routine refreshes (volume without value —
only reuse is recorded).

</details>

Read API: `GET /organizations/{id}/audit-events?type=&actorId=&resourceId=&limit=&cursor=`
— requires `audit.read` (OWNER/ADMIN), newest first, keyset on
`(occurred_at, id)`, index-backed and EXPLAIN-checked. A MEMBER gets `403`; a
non-member gets the byte-identical organization `404`. Reusing a cursor with
different filters gives `400`.

### Transactional outbox

```mermaid
flowchart LR
    subgraph tx["business transaction"]
        change["change"] --> row["outbox row"]
    end
    row -->|commit| pending["PENDING<br/>available_at <= now()"]
    pending -->|"claim: FOR UPDATE SKIP LOCKED<br/>attempts+1, 60 s lease"| claimed["CLAIMED"]
    claimed -->|"consumers ok"| published["PUBLISHED"]
    claimed -->|"consumer failed"| retry["RETRY<br/>backoff 2^(n-1) ≤ 5 min"]
    retry --> pending
    claimed -->|"attempt 10"| dead["DEAD<br/>kept, logged, needs a human"]
    claimed -->|"unreadable payload"| dead
    published -->|"7 days"| purged["purged"]
```

- One `INSERT` per event, in the business transaction, so the event exists **if
  and only if** the change committed.
- The stored type is the class's **simple name** (`IntegrationEventTypes` scans
  the classpath and fails startup on a clash), so moving an event to another
  package does not orphan rows in flight.
- Claim is `FOR UPDATE SKIP LOCKED` with a 1-minute lease; two relays drain 40
  events concurrently and each is delivered exactly once.
- Consumers run **inside** the relay's transaction together with the "published"
  marker: a failure rolls back both and the event is retried (at least once).
- The original **tenant and caller** are replayed while consumers run and until
  after the commit, so their access checks and audit records behave as in the
  request.
- **No ordering guarantee**: consumers decide from current state (or the event's
  own timestamp). `AssigneeReconciliation` does exactly that after a removal from
  the organization, a project membership change, or a project turning PRIVATE.
- Persisted on the way: `attempts`, `last_error` (class name only), `dead_at`,
  `published_at`. `OutboxRelay.backlog()` exposes pending/dead counts for
  operators. An hourly cleanup purges delivered rows older than 7 days and
  `processed_events` older than 30 days.
- Integration tests run with the relay **off** and call `drainAll()` for
  determinism.

### Broker transport

The broker path exists and is tested, but it is **opt-in**
(`nexus.messaging.enabled=true`). With the property absent, the
`@ConditionalOnProperty` beans do not exist and every consumer runs locally in
the relay — that is the default, including in the compose `app` profile.

```mermaid
flowchart LR
    relay["OutboxRelay<br/>(inside the delivery transaction)"] -->|"publish + waitForConfirmsOrDie<br/>message-id = eventId"| ex{{"topic exchange<br/>nexus.events"}}
    ex -->|"issue.* / issue.IssueCreated"| q["durable queue"]
    q -->|"consumer ok → ack after commit"| ok[["done"]]
    q -->|"failure → republish with attempt+1, ack"| rq["<queue>.retry<br/>TTL 10 s"]
    rq -->|"TTL expires → dead-letter back"| q
    q -->|"maxAttempts reached"| dlq["<queue>.dlq"]
    q -->|"poison: unreadable/unknown"| dlq
```

- Routing key `<context>.<EventType>`, so a subscriber can bind by context or by
  event.
- Persistent messages, publisher confirms; tenant and caller travel as headers.
- Two subscriptions exist: `nexus.notifications` (issue events plus
  `MemberRemovedFromOrganization`) and `nexus.deployments`
  (`DeploymentRequested`, `DeploymentStatusChanged`). A consumer is local **or**
  remote, never both.
- Retry is a fixed 10-second delay on a separate TTL queue (no head-of-line
  blocking), 5 attempts, then the DLQ.
- A broker outage **delays** events, never kills them: the relay gives the
  attempt back and retries in 15 s, and `/actuator/health` stays UP because the
  outbox buffers (the Rabbit health indicator is disabled on purpose). RPC
  calls are bounded (`channel-rpc-timeout: 5s`, heartbeat 10 s), so a frozen
  broker is an exception in seconds, not ten minutes.

### Exactly-once effects

At-least-once delivery plus a deduplication record committed with the consumer's
own writes (ADR-028):

```mermaid
sequenceDiagram
    autonumber
    participant R as Relay / broker listener
    participant P as ProcessedEvents
    participant C as Consumer
    participant DB as PostgreSQL

    R->>P: consumeOnce(consumer, event, eventId)
    P->>DB: INSERT processed_events (consumer, event_id)<br/>ON CONFLICT DO NOTHING
    alt inserted
        P->>C: consume(event, eventId)
        C->>DB: writes (same transaction)
        DB-->>P: COMMIT both
    else duplicate
        P-->>R: false — skipped
    end
```

For HTTP mutations, `IdempotencyKeyFilter` gives the same guarantee:

- Only on **authenticated, mutating** requests, never on `/auth/*` (replaying a
  login response would leak a token).
- A PostgreSQL transaction lock coordinates requests for the same user and
  key. The reservation, business operation and stored response commit together.
  If the database connection is interrupted before commit, the same key can be
  retried once the database accepts traffic.
- Same key + same body → the stored status, content type and body are replayed
  with `Idempotent-Replayed: true`. Same key + different body →
  `422 idempotency_key_reused`. Still running → `409
  idempotency_request_in_progress` with `Retry-After: 1`.
- A `5xx` or a `429` rolls back the transaction so a later retry can run.
- Keys expire after 24 h; expired rows are deleted opportunistically.
- A client that sends an `Idempotency-Key` while the database is unreachable
  gets `503 idempotency_unavailable` rather than an unsafe retry.

### Notifications

```mermaid
flowchart LR
    subgraph events["integration events"]
        e1["IssueCreated"]
        e2["IssueAssigned"]
        e3["IssueStatusChanged"]
        e4["MemberRemovedFromOrganization"]
    end
    e1 --> c["NotificationConsumer"]
    e2 --> c
    e3 --> c
    e4 --> c
    c --> who{"recipients"}
    who -->|"created"| m["explicit project members"]
    who -->|"assigned"| a["new assignee"]
    who -->|"status"| s["assignee + creator"]
    c --> skip["never the actor"]
    c --> access{"can see the project NOW?"}
    access -->|no| drop["dropped — no leak"]
    access -->|yes| n[("notifications")]
    n --> push["RealtimePublisher<br/>to /user/queue/notifications"]
```

- Access is checked **at delivery**, because delivery may be late; someone who
  lost access gets nothing. Leaving the organization deletes that person's
  notifications from it.
- Duplicates are skipped by `processed_events`, with
  `uq_notifications_event_recipient` as a safety net.
- The payload is ids and enums; the client fetches the issue it displays. A
  notification is never a second copy of the issue.
- Read API is personal: `GET /me/notifications`, unread count, mark one/all
  read. There is no cross-user notification endpoint.

### Realtime

```mermaid
flowchart LR
    subgraph writer["where the event is consumed"]
        consumer["ProjectActivityConsumer / NotificationConsumer"]
        pub["RealtimePublisher<br/>after commit, ids only"]
    end
    consumer --> pub
    pub --> local{"nexus.realtime.fanout"}
    local -->|local| stomp["SimpleBroker in this process"]
    local -->|redis| redis[("Redis Pub/Sub<br/>nexus:realtime")]
    redis --> other["every api instance"]
    other --> stomp2["their SimpleBroker"]
    stomp --> client["STOMP /ws<br/>/topic/projects/{id}"]
    stomp2 --> client
```

- Endpoint `/ws`, STOMP; the token travels in `CONNECT` **only**.
- Subscriptions are deny-by-default: `/topic/projects/{uuid}` if the user can see
  that project, or `/user/queue/notifications`. Anything else is refused.
- Access is re-checked on **every outgoing message**, including fan-out arriving
  from another instance. Code on broker threads clears `TenantContext` after the
  check.
- Payloads are ids only (`eventId`, `type`, `issueId`, `projectId`,
  `occurredAt`); clients refetch what they render. Realtime is best-effort; the
  database is the truth.
- **More than one process requires `nexus.realtime.fanout=redis`** (ADR-032).
  Split roles or replicas with `local` would deliver each event to only the
  instance that consumed it.
