# Features and business rules

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## What it does today

```mermaid
flowchart LR
    subgraph core["Identity and workspace"]
        direction TB
        idn["identity<br/>register · login · refresh · OIDC<br/>verify · reset · deactivate"]
        org["organization<br/>RBAC · members · teams"]
        prj["project<br/>visibility · members · archive"]
        iss["issue<br/>keys · workflow · comments · labels"]
    end

    subgraph ops["Operations"]
        direction TB
        env["deployment<br/>environments · deployments<br/>step-by-step worker"]
        inc["incident<br/>alert rules · samples<br/>timeline · severity"]
        aut["automation<br/>trigger → action<br/>claimed, idempotent"]
    end

    subgraph plat["Platform"]
        direction TB
        aud["audit<br/>55 event types · append-only"]
        ntf["notification<br/>in-app inbox"]
        rtm["realtime<br/>STOMP · access re-checked"]
        shr["shared kernel<br/>outbox · idempotency · cache<br/>rate limits · observability"]
    end

    idn --> org --> prj --> iss
    prj --> env --> inc
    inc --> aut
    env --> aut
    iss -.-> aud
    env -.-> aud
    inc -.-> aud
    aut -.-> aud
    iss -.-> ntf
    ntf -.-> rtm
    shr -.-> core
    shr -.-> ops
    shr -.-> plat
```

| Area | What a user can do | Rules that make it safe |
|---|---|---|
| **Identity** | Register, log in, rotate sessions, verify e-mail, reset/change password, deactivate, or sign in through one external OIDC provider | 15-minute JWT, rotating refresh families, one BCrypt comparison per login path, per-account throttle, per-IP limits |
| **Organization** | Create an org, invite people by e-mail, change roles, leave | Three seeded roles; the last OWNER cannot be demoted or removed; permissions re-checked under a row lock |
| **Projects** | Create `PRIVATE` or `ORGANIZATION` projects, manage members, archive/restore | Every project and issue access goes through `ProjectAccessService`; archived means read-only for content |
| **Issues** | Create with `KEY-42`, edit, assign, move through the workflow, comment, label, trash/restore | Workflow only in `IssueStatusTransitions`; every mutation is a version-conditioned `UPDATE`; numbers come from an atomic counter |
| **Environments** | Define up to 50 per project with a `tier` (`DEVELOPMENT`, `STAGING`, `PRODUCTION`) | Keys on `tier`, never on the free-form name; never hard-deleted |
| **Deployments** | Request a release, watch BUILD → TEST → DEPLOY → VERIFY, cancel in flight | State machine only in `DeploymentTransitions`; one step per delivery; a status-conditioned UPDATE picks a winner |
| **Incidents** | Push samples, let rules open `INCIDENT-n`, acknowledge, investigate, mitigate, resolve, add notes | One unresolved incident per rule under the rule's row lock; people resolve incidents, nothing auto-resolves |
| **Teams** | Group organization members, archive/restore | A team member row references the organization membership (`ON DELETE CASCADE`); max 200 members |
| **Automations** | `DEPLOYMENT_FINISHED` → open an incident; `INCIDENT_OPENED` → add a note | Closed trigger/action enums; each (automation, event) claimed before acting; graph is acyclic |
| **Audit** | Read the organization trail | Append-only by trigger; identifiers and enums only; a build test fails on an unmapped event |
| **Notifications** | Read the personal inbox, unread count, mark read | Fan-out decides from current access at delivery time; leaving the org deletes their notifications there |
| **Realtime** | Subscribe to `/topic/projects/{id}` or `/user/queue/notifications` | Deny-by-default subscriptions; access re-checked on every outgoing message; ids only |

### Deliberately not here yet

No Terraform or cloud environment (12.4, deferred), and no production load
qualification: the load and chaos numbers come from a laptop lab
([`docs/performance`](../performance/), [`docs/chaos`](../chaos/)), next to
the local recovery tests in [`tests/operational`](../../tests/operational/). The
Kubernetes manifests were tested on kind only. Deployments run a
**simulated executor**; see [Deployments](#deployments). What is built and what
is not: [`system-context.md`](../architecture/system-context.md). The processes
and their connections: [`container-view.md`](../architecture/container-view.md).



## Business rules

### Identity

- **Registration.** E-mail trimmed and lower-cased, syntax validated. Password
  policy (ADR-007): NFC-normalised; at least 8 code points; at most **72 UTF-8
  bytes** (BCrypt truncates beyond that); no emoji, no invisible/control/format
  characters, no leading or trailing space.
- **Duplicates.** `409 email_already_in_use` — a documented enumeration
  trade-off (ADR-019), mitigated by the per-IP registration limit (10/hour).
  The race is handled by translating only `uq_users_email`, never by catching an
  exception in the service.
- **Account tokens.** E-mail verification: 24 h, single use. Password reset:
  30 min, single use. 256 random bits, stored only as SHA-256, consumed with a
  conditional `UPDATE`.
- **Mail.** Only through `TransactionalMailer`: after commit, asynchronous. A
  rolled-back transaction never sends a link to a token that does not exist.
  One-time secrets never travel in an event.
- **Deactivation.** Requires the current password, is refused with
  `409 sole_owner` if the user is the only OWNER anywhere (checked through an
  `AccountDeactivationGuard` implemented by the organization context), and
  revokes all refresh sessions.

### Organizations and RBAC

Roles and permissions are rows (`V2`, `V4`, `V6`, `V16`, `V25`); the database is
the source of truth and `RbacSeedIntegrationTest` keeps the enum in sync.

| Permission | Code | OWNER | ADMIN | MEMBER |
|---|---|:---:|:---:|:---:|
| Read members | `member.read` | yes | yes | yes |
| Create projects | `project.create` | yes | yes | — |
| Manage MEMBER/ADMIN | `member.manage` | yes | yes | — |
| Grant/revoke/remove OWNER | `owner.manage` | yes | — | — |
| Manage every project (including PRIVATE) | `project.manage` | yes | yes | — |
| Read the audit trail | `audit.read` | yes | yes | — |
| Create/rename/archive teams, manage members | `team.manage` | yes | yes | — |

- Creating an organization inserts the creator as `OWNER` in the same
  transaction.
- Adding an `OWNER`, changing a role to/from `OWNER`, or removing an `OWNER`
  additionally requires `owner.manage`.
- Any member may leave (delete their own id) without a permission check.
- Demoting, removing or leaving the last `OWNER` → `409 last_owner`, decided
  under the organization row lock (ADR-013).
- Leaving deletes that user's project grants **in the same transaction**
  (`V19` binds a grant to the organization membership that authorised it), even
  with the relay paused. Assignments they can no longer see are cleaned up by
  the outbox.

```mermaid
flowchart TD
    start(["Caller wants to change a membership"]) --> member{"member of the org?"}
    member -->|no| nf["404 organization_not_found"]
    member -->|yes| lock["SELECT ... FOR UPDATE on the organization"]
    lock --> perm{"hasPermission under the lock?"}
    perm -->|no| fb["403 forbidden"]
    perm -->|yes| owners{"would it leave zero OWNERs?"}
    owners -->|yes| lo["409 last_owner"]
    owners -->|no| apply["apply change + event → audit + outbox"]
```

### Projects and visibility

```mermaid
flowchart LR
    subgraph org["ORGANIZATION visibility"]
        m1["every org member sees it"]
    end
    subgraph priv["PRIVATE visibility"]
        m2["project members"]
        m3["org OWNER/ADMIN with project.manage"]
    end
    creator["creator"] --> m2
    new["new project (default)"] --> priv
```

- `ORGANIZATION`: every member of the owning organization sees the project and
  its issues. `PRIVATE`: only project members, plus OWNER/ADMIN. The migration
  to `V6` set **existing** projects to `ORGANIZATION` so nobody silently lost
  access.
- The creator is inserted as a project member in the same transaction.
- Changing visibility, adding/removing other members, archive and restore
  require `project.manage`. Any project member may leave.
- Archived projects are read-only for content and hidden from the default
  listing (`?archived=true` lists them); governance still works.
- Keys are immutable: changing one would break every `KEY-123` already quoted
  elsewhere.

### Issues, keys and workflow

```mermaid
stateDiagram-v2
    [*] --> BACKLOG
    BACKLOG --> TODO
    BACKLOG --> IN_PROGRESS
    BACKLOG --> CANCELLED
    TODO --> BACKLOG
    TODO --> IN_PROGRESS
    TODO --> CANCELLED
    IN_PROGRESS --> TODO
    IN_PROGRESS --> IN_REVIEW
    IN_PROGRESS --> DONE
    IN_PROGRESS --> CANCELLED
    IN_REVIEW --> IN_PROGRESS
    IN_REVIEW --> DONE
    IN_REVIEW --> CANCELLED
    DONE --> TODO: reopen
    DONE --> IN_PROGRESS: reopen
    CANCELLED --> BACKLOG: restore
```

- The table lives **only** in `IssueStatusTransitions` (ADR-015). An illegal
  move returns `409 invalid_transition` with `currentStatus` and `allowed`, so a
  UI can offer only legal moves. Staying in the same status is not a transition.
- Creation requires visibility of a non-archived project; initial status
  `BACKLOG`, priority defaults to `MEDIUM`.
- The key is `<PROJECT_KEY>-<number>`; the number comes from one atomic
  `UPDATE … RETURNING` in the insert transaction, so a rollback leaves no gap.
- Lookup by key is scoped to the organization:
  `GET /organizations/{orgId}/issues/ENG-42`.
- Edits are partial (`null` = unchanged; an empty description clears it), and
  every mutation is a version-conditioned `UPDATE … WHERE id = ? AND version = ?`.
  A stale `expectedVersion` → `409 version_conflict` plus the real
  `currentVersion`.
- The assignee must be able to see the project, otherwise `400 invalid_assignee`.
  `assigneeId: null` unassigns.

### Comments and labels

**Comments** — anyone who can see the issue reads and writes; only the author
edits (version-checked); the author or a `project.manage` holder deletes. Bodies
are plain text, 1–10 000 characters, stored verbatim and never rendered as HTML
(clients escape, ADR-016). Deleting a comment deliberately has no version check:
moderation should not fail because someone edited concurrently.

**Labels** — curated per project by managers; names unique per project
case-insensitively; colour `#RRGGBB`. Attach/detach are idempotent set operations
(`ON CONFLICT DO NOTHING`), so concurrent label changes never conflict and a
no-op is not audited. Labels are batch-loaded per page (one query, no N+1).

### Import, export and the repository link

**Import** (ADR-074): project managers, up to 100 issues per call, all or nothing. An issue is
imported once per (project, source, external id), even after it goes to the trash. `dryRun` is
required: it runs the same checks and writes nothing. Issues keep their status and creation date, the
person who imports becomes the creator, and nobody is notified. An import can leave a project with
at most 200 labels.

**Export** (web client): what the caller can read, without the trash, comments or people. Above
1,250 issues (or 20 MB) it comes in parts, and the import warns that a part is not the whole project.

**Repository link**: managers set one address, stored as `https://host/owner/name`. Its format is an
allowlist, because people paste commands built from it into a terminal. Nexus never opens it.

### Environments

An environment is a named target inside a project (ADR-038). The **name** is
free-form (`prod-eu`, `qa-2`); policy keys on the **tier**
(`DEVELOPMENT`, `STAGING`, `PRODUCTION`), never on the name.

- Resolved **within the project in the path**; a foreign id is
  `404 environment_not_found`, byte-identical to a nonexistent one.
- At most **50 per project**, counted under the project row lock.
- Never hard-deleted: deployments reference them. Archived environments are
  read-only for new deployments and can be restored.
- Name is a lowercase slug (`^[a-z0-9][a-z0-9-]{0,39}$`, max 40), unique per
  project, and **can be renamed** — which is exactly why every policy keys on
  `tier` and not on the name: renaming `prod-eu` to `prod` changes no behaviour.

### Deployments

A deployment is a request to release a version to an environment (ADR-039). The
request returns `202` with `QUEUED`; a worker runs **one step per delivered
event**. The state machine lives only in `DeploymentTransitions`.

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> BUILDING
    BUILDING --> TESTING
    TESTING --> DEPLOYING
    DEPLOYING --> VERIFYING
    VERIFYING --> SUCCEEDED
    BUILDING --> FAILED: build failure
    TESTING --> FAILED: test failure
    DEPLOYING --> ROLLING_BACK: failure + target
    VERIFYING --> ROLLING_BACK: failure + target
    DEPLOYING --> FAILED: failure, no target
    VERIFYING --> FAILED: failure, no target
    ROLLING_BACK --> ROLLED_BACK
    ROLLING_BACK --> ROLLBACK_FAILED
    QUEUED --> CANCELLED: cancel
    BUILDING --> CANCELLED: cancel
    TESTING --> CANCELLED: cancel
    DEPLOYING --> CANCELLED: cancel
    VERIFYING --> CANCELLED: cancel
    FAILED --> [*]
    SUCCEEDED --> [*]
    ROLLED_BACK --> [*]
    ROLLBACK_FAILED --> [*]
    CANCELLED --> [*]
```

| Status | Step | Touches the environment? |
|---|---|---|
| `BUILDING` | `BUILD` | no |
| `TESTING` | `TEST` | no |
| `DEPLOYING` | `DEPLOY` | yes |
| `VERIFYING` | `VERIFY` | yes |
| `ROLLING_BACK` | `ROLLBACK` | yes |

- Each event says "deployment X reached status S". If X is **still** in S, the
  runner executes S's step and, in the same transaction as the delivery record,
  moves X to the next status, writes the timeline and publishes the next event.
  A duplicate or late event finds X elsewhere and does nothing.
- Executors are idempotent per `(deployment, step)`; they return `true`/`false`
  for a definitive answer and **throw** for "could not find out" (retried, then
  dead-lettered).
- A cancel racing a step: the status-conditioned `UPDATE` lets exactly one win.
- `uq_deployments_active_environment` allows one in-flight deployment per
  environment; a second request gets `409 deployment_in_progress`.
- A `PRODUCTION` deployment requires `project.manage`; others require write
  access. `Idempotency-Key` is honoured.
- **The executor is simulated.** `SimulatedDeploymentExecutor` builds and
  deploys nothing; every step succeeds. Failure is deterministic through semver
  build metadata: `1.4.2+fail-verify` fails `VERIFY`, and
  `1.0+fail-deploy.fail-rollback` fails `DEPLOY` then `ROLLBACK`. A real
  integration replaces it via `nexus.deployment.executor`.

### Incidents and alert rules

```mermaid
stateDiagram-v2
    [*] --> OPEN
    OPEN --> ACKNOWLEDGED
    OPEN --> RESOLVED
    ACKNOWLEDGED --> INVESTIGATING
    ACKNOWLEDGED --> MITIGATED
    ACKNOWLEDGED --> RESOLVED
    INVESTIGATING --> MITIGATED
    INVESTIGATING --> RESOLVED
    MITIGATED --> INVESTIGATING
    MITIGATED --> RESOLVED
    RESOLVED --> [*]
```

An incident has a per-organization human number (`INCIDENT-7`), a severity
(`SEV1`–`SEV4`, default `SEV3`), an optional environment, and a source: a
person, an alert rule or an automation. The workflow lives only in
`IncidentTransitions`; status changes are version-conditioned. **People resolve
incidents — nothing auto-resolves.**

```mermaid
sequenceDiagram
    autonumber
    participant M as Monitoring system
    participant S as MetricSampleService
    participant R as AlertRule (row lock)
    participant C as incident_counters
    participant I as incidents

    M->>S: POST /projects/{id}/metric-samples {metric, value}
    S->>R: lock every enabled rule for this metric
    loop each breached rule
        S->>I: unresolved incident already?
        alt yes
            Note over S,I: nothing happens — one per rule
        else no
            S->>C: upsert counter, RETURNING value
            S->>I: insert INCIDENT-n (status OPEN)
        end
    end
    S-->>M: 202 with the incidents opened
```

- A rule is `metric` + `comparator` (`GT`, `GTE`, `LT`, `LTE`) + `threshold` +
  `severity`, optionally scoped to an environment. At most **100 rules per
  project**.
- The rule row is locked while deciding, so two samples evaluated at once open
  one incident and burn one number. `uq_incidents_unresolved_rule` is the safety
  net.
- The timeline records `OPENED`, `STATUS_CHANGED` and `NOTE` entries; notes are
  plain text. Notes and transitions are keyset-listed, newest first.
- `GET /projects/{id}/incidents/{incidentId}` returns `allowedTransitions`, so a
  client never guesses.

### Teams

```mermaid
flowchart LR
    org["organization"] --> mem["organization_members"]
    mem --> tm["team_members<br/>ON DELETE CASCADE"]
    team["teams<br/>slug unique per org"] --> tm
    user["users"] --> tm
```

- A team is a named group inside an organization: "Platform", "Payments
  on-call". The **slug** is the stable identifier (unique per organization,
  archived teams included); the name is free text (max 100 characters).
- At most **200 members per team**. Adding is idempotent (`201` added, `204`
  already a member); removal is idempotent.
- A team member row references the **organization membership**, not just the
  user; adding locks that membership (`lockMembershipId`). Removing the person
  from the organization therefore removes them from every team, and the database
  enforces it.
- Never hard-deleted: archived teams are read-only and keep their history.
- Requires `team.manage` (OWNER/ADMIN) to create, rename, archive or change
  members; any member may read.

### Automations

Two triggers, two actions, and each trigger allows exactly one action (ADR-042):

```mermaid
flowchart LR
    df["DEPLOYMENT_FINISHED<br/>statuses + optional environment"] -->|"allowed action"| oi["OPEN_INCIDENT<br/>severity"]
    io["INCIDENT_OPENED<br/>min severity"] -->|"allowed action"| an["ADD_INCIDENT_NOTE<br/>note"]
    oi -.->|"causes"| io
    an -.->|"causes nothing"| done[["terminates"]]
```

- While an incident from the same automation and environment is unresolved, another
  failure adds a **note** to it instead of opening a new one (ADR-075). Once that
  incident is resolved, the next failure opens a new one.
- `OPEN_INCIDENT` causes `INCIDENT_OPENED`; `ADD_INCIDENT_NOTE` causes nothing.
  `AutomationAcyclicityTest` walks `causes()` and fails on a cycle, so an
  automation cannot loop.
- At most **50 automations per project**. They are immutable after creation;
  only enable/disable changes.
- The consumer **claims** `(automation, eventId)` in `automation_runs` before
  acting, inside the delivery transaction. A redelivery finds the claim and
  skips.
- Preconditions are booleans, never caught exceptions: `lockActive(projectId)`
  locks the project and returns false if it is archived or missing, and the run
  is recorded as `SKIPPED` with a reason (`project_archived`,
  `incident_not_found`).
- `GET …/automations/{id}/runs` shows `DONE` and `SKIPPED` runs with the reason,
  keyset-paginated.

### Archive and trash

| Action | Who | Effect |
|---|---|---|
| `POST /projects/{id}/archive` | `project.manage` | Content writes → `409 project_archived`; hidden from the default listing; governance still works |
| `POST /projects/{id}/restore` | `project.manage` | Writable again |
| `POST /projects/{id}/environments/{envId}/archive` | `project.manage` | No new deployments; idempotent |
| `POST /organizations/{id}/teams/{teamId}/archive` | `team.manage` | Read-only team; idempotent |
| `DELETE /issues/{id}?expectedVersion=` | `project.manage` | Soft-delete; invisible to everyone else as a uniform `404` |
| `GET /projects/{id}/issues/trash` | `project.manage` | The trash, keyset-paginated |
| `POST /issues/{id}/restore` | `project.manage` | Back to visibility |

Nothing is hard-deleted through the API. There is no purge job.
