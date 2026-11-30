# Domain model

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Domain model

```mermaid
erDiagram
    USERS ||--o{ ORGANIZATION_MEMBERS : "joins"
    ORGANIZATIONS ||--o{ ORGANIZATION_MEMBERS : "has"
    ROLES ||--o{ ORGANIZATION_MEMBERS : "grants"
    ROLES ||--o{ ROLE_PERMISSIONS : "has"
    PERMISSIONS ||--o{ ROLE_PERMISSIONS : "in"

    ORGANIZATIONS ||--o{ PROJECTS : "owns"
    PROJECTS ||--o{ PROJECT_MEMBERS : "has"
    USERS ||--o{ PROJECT_MEMBERS : "joins"
    ORGANIZATION_MEMBERS ||--o{ PROJECT_MEMBERS : "authorises"

    PROJECTS ||--o{ ISSUES : "contains"
    USERS ||--o{ ISSUES : "creates"
    USERS ||--o{ ISSUES : "assigned"

    ISSUES ||--o{ ISSUE_COMMENTS : "has"
    USERS ||--o{ ISSUE_COMMENTS : "writes"

    PROJECTS ||--o{ ISSUE_LABELS : "defines"
    ISSUES ||--o{ ISSUE_LABEL_ASSIGNMENTS : "tagged"
    ISSUE_LABELS ||--o{ ISSUE_LABEL_ASSIGNMENTS : "applied"

    PROJECTS ||--o{ ENVIRONMENTS : "defines"
    ENVIRONMENTS ||--o{ DEPLOYMENTS : "targets"
    DEPLOYMENTS ||--o{ DEPLOYMENT_TRANSITIONS : "timeline"
    USERS ||--o{ DEPLOYMENTS : "requests"

    PROJECTS ||--o{ ALERT_RULES : "defines"
    ALERT_RULES ||--o{ INCIDENTS : "opens"
    PROJECTS ||--o{ INCIDENTS : "has"
    ENVIRONMENTS ||--o{ INCIDENTS : "scoped to"
    INCIDENTS ||--o{ INCIDENT_TIMELINE : "timeline"

    ORGANIZATIONS ||--o{ TEAMS : "has"
    TEAMS ||--o{ TEAM_MEMBERS : "contains"
    ORGANIZATION_MEMBERS ||--o{ TEAM_MEMBERS : "backs"

    PROJECTS ||--o{ AUTOMATIONS : "has"
    AUTOMATIONS ||--o{ AUTOMATION_RUNS : "claims"
    AUTOMATIONS ||--o{ INCIDENTS : "may open"

    USERS ||--o{ NOTIFICATIONS : "receives"
    USERS ||--o{ USER_TOKENS : "receives"
    USERS ||--o{ REFRESH_TOKENS : "owns"
    USERS ||--o{ EXTERNAL_IDENTITIES : "links"

    USERS {
        uuid id PK
        varchar email UK
        varchar password_hash
        varchar display_name
        boolean is_active
        timestamptz email_verified_at
        timestamptz password_changed_at
        bigint version
    }
    ORGANIZATIONS {
        uuid id PK
        varchar name
        varchar slug UK
        bigint version
    }
    ORGANIZATION_MEMBERS {
        uuid id PK
        uuid organization_id FK
        uuid user_id FK
        uuid role_id FK
    }
    PROJECTS {
        uuid id PK
        uuid organization_id FK
        varchar name
        varchar key
        varchar visibility
        int next_issue_number
        timestamptz archived_at
        bigint version
    }
    PROJECT_MEMBERS {
        uuid id PK
        uuid project_id FK
        uuid user_id FK
        uuid organization_member_id FK
    }
    ISSUES {
        uuid id PK
        uuid project_id FK
        int number
        varchar title
        text description
        varchar status
        varchar priority
        uuid assignee_id FK
        uuid creator_id FK
        timestamptz deleted_at
        uuid deleted_by FK
        bigint version
    }
    ISSUE_COMMENTS {
        uuid id PK
        uuid issue_id FK
        uuid author_id FK
        text body
        bigint version
    }
    ISSUE_LABELS {
        uuid id PK
        uuid project_id FK
        varchar name
        varchar color
        bigint version
    }
    ENVIRONMENTS {
        uuid id PK
        uuid project_id FK
        varchar name
        varchar tier
        timestamptz archived_at
        bigint version
    }
    DEPLOYMENTS {
        uuid id PK
        uuid project_id FK
        uuid environment_id FK
        varchar release
        varchar status
        uuid requested_by FK
        uuid rollback_target_id FK
        timestamptz finished_at
        bigint version
    }
    DEPLOYMENT_TRANSITIONS {
        uuid id PK
        uuid deployment_id FK
        varchar status
        varchar step
        timestamptz occurred_at
    }
    ALERT_RULES {
        uuid id PK
        uuid project_id FK
        varchar metric
        varchar comparator
        numeric threshold
        varchar severity
        uuid environment_id FK
        boolean enabled
    }
    INCIDENTS {
        uuid id PK
        uuid organization_id FK
        uuid project_id FK
        uuid environment_id FK
        uuid alert_rule_id FK
        uuid automation_id FK
        varchar number
        varchar severity
        varchar status
        timestamptz opened_at
        timestamptz resolved_at
        bigint version
    }
    INCIDENT_TIMELINE {
        uuid id PK
        uuid incident_id FK
        varchar kind
        varchar body
        uuid actor_id
        timestamptz occurred_at
    }
    TEAMS {
        uuid id PK
        uuid organization_id FK
        varchar slug
        varchar name
        text description
        timestamptz archived_at
        bigint version
    }
    TEAM_MEMBERS {
        uuid team_id FK
        uuid user_id FK
        uuid organization_member_id FK
    }
    AUTOMATIONS {
        uuid id PK
        uuid project_id FK
        varchar name
        varchar trigger_type
        varchar action_type
        jsonb condition
        boolean enabled
        bigint version
    }
    AUTOMATION_RUNS {
        uuid id PK
        uuid automation_id FK
        uuid event_id
        varchar outcome
        varchar reason
        timestamptz occurred_at
    }
    NOTIFICATIONS {
        uuid id PK
        uuid recipient_id FK
        uuid tenant_id FK
        varchar type
        uuid issue_id FK
        uuid project_id FK
        uuid actor_id
        uuid event_id
        jsonb data
        timestamptz read_at
    }
    USER_TOKENS {
        uuid id PK
        uuid user_id FK
        varchar purpose
        varchar token_hash UK
        timestamptz expires_at
        timestamptz used_at
    }
    REFRESH_TOKENS {
        uuid id PK
        uuid user_id FK
        uuid family_id
        varchar token_hash UK
        timestamptz expires_at
        timestamptz family_expires_at
        timestamptz rotated_at
        timestamptz revoked_at
    }
    EXTERNAL_IDENTITIES {
        uuid id PK
        uuid user_id FK
        varchar issuer
        varchar subject
    }
```

Plus the platform tables that are not part of the domain ERD:

| Table | Purpose |
|---|---|
| `audit_events` | Append-only trail; triggers refuse `UPDATE`, `DELETE` and `TRUNCATE`. `tenant_id` is `NULL` for platform events. |
| `outbox_events` | Integration events written with the business change; claimed and delivered by the relay. |
| `processed_events` | `(consumer, event_id)` deduplication, committed with the consumer's writes. |
| `idempotency_keys` | Reserved `Idempotency-Key` per user plus the stored response, 24 h. |
| `login_throttles` | Per-e-mail attempt counters, shared by every instance. |
| `incident_counters` | Per-organization `INCIDENT-n` counter (atomic upsert). |

### Invariants

| Invariant | How it is guaranteed |
|---|---|
| An organization always has at least one `OWNER` | `SELECT … FOR UPDATE` on the organization row; permission re-checked under the lock |
| A project key is immutable and unique per organization | Value object + `uq_projects_org_key`, translated to `409` |
| An issue number is unique per project and never reused | `UPDATE projects … RETURNING next_issue_number` in the insert transaction |
| An `INCIDENT-n` number is never reused | `incident_counters` upsert, never `max + 1` |
| A trashed issue is invisible to everyone else | `deleted_at` filter inside the access check, uniform `404` |
| An archived project is read-only for content | `requireWritable` → `409 project_archived` |
| A rule opens at most one unresolved incident | `uq_incidents_unresolved_rule` + decision under the rule's row lock |
| An automation acts once per `(automation, event)` | `automation_runs` claim before the action, in the delivery transaction |
| A deployment step runs once per status | Status-conditioned `UPDATE`; duplicate delivery finds another status and does nothing |
| Every state-changing action is audited | `BEFORE_COMMIT` recorder + `AuditCoverageArchitectureTest` |
