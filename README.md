# NEXUS

**Distributed Engineering & Operations Platform — API Core**

NEXUS is a multi-tenant REST API where engineering teams manage
organizations, projects, issues, comments and labels. It is built as a
**modular monolith** (ADR-001) on Java 21 / Spring Boot 4.2 / PostgreSQL 16,
with a strict bounded-context structure, tenant isolation, optimistic
concurrency control, keyset pagination and an explicit security model.

The backend is the current deliverable. The browser client is intentionally
empty until the API is worth pointing a UI at (see [`apps/web`](apps/web/README.md)).

---

## Table of contents

- [What works today](#what-works-today)
- [Quick start](#quick-start)
- [Try the API](#try-the-api)
- [Architecture](#architecture)
  - [System context](#system-context)
  - [Runtime containers](#runtime-containers)
  - [Modular monolith and bounded contexts](#modular-monolith-and-bounded-contexts)
  - [Layering and dependency rules](#layering-and-dependency-rules)
  - [Request pipeline and tenancy](#request-pipeline-and-tenancy)
  - [Authentication and session flows](#authentication-and-session-flows)
- [Domain model](#domain-model)
- [Business rules](#business-rules)
  - [Identity](#identity)
  - [Organizations and RBAC](#organizations-and-rbac)
  - [Projects and visibility](#projects-and-visibility)
  - [Issues, keys and workflow](#issues-keys-and-workflow)
  - [Comments and labels](#comments-and-labels)
  - [Cross-context consistency](#cross-context-consistency)
- [API reference](#api-reference)
  - [Conventions](#conventions)
  - [Errors](#errors)
  - [Endpoints](#endpoints)
- [Security model](#security-model)
- [Data, migrations and concurrency](#data-migrations-and-concurrency)
- [Configuration](#configuration)
- [Observability](#observability)
- [Testing and CI](#testing-and-ci)
- [Project status and roadmap](#project-status-and-roadmap)
- [Architecture decision records](#architecture-decision-records)
- [Known gaps and review notes](#known-gaps-and-review-notes)
- [Contributing and license](#contributing-and-license)

---

## What works today

| Area | Capabilities |
| --- | --- |
| **Account** | Register, sign in, refresh/logout sessions, view profile, verify e-mail, resend verification, forgot/reset password, change password, deactivate account. |
| **External identity** | Accept access tokens from one external OIDC provider (Keycloak locally) as a Resource Server, with JIT provisioning. |
| **Organizations** | Create organizations, list your organizations, read one, list members, add/re-role/remove members, leave. |
| **Projects** | Create projects (private or organization-visible), list/read, change visibility, manage project members, archive/restore. |
| **Issues** | Create with human keys (`ENG-1`), read by UUID or key, filter/sort/page listings, edit details, assign/unassign, move through a fixed workflow, trash/restore. |
| **Collaboration** | Comments (author edit, author/manager delete) and project labels (manager-curated, idempotent attach/detach). |
| **Platform** | Flyway schema, health probes, structured logs with trace/user/tenant, Micrometer/OpenTelemetry, Testcontainers integration suite, ArchUnit architecture tests. |

Not implemented yet: audit log, outbox/RabbitMQ, notifications, WebSocket,
cache, rate limiting, deployments/incidents/teams/automations, AI, frontend,
Kubernetes/Terraform, load and chaos tests. See
[`docs/ROADMAP.md`](docs/ROADMAP.md) for the full plan.

---

## Quick start

### Prerequisites

- JDK 21
- Docker with Compose
- Internet access on the first run (Maven dependencies, Docker images)
- The Maven Wrapper is included — no separate Maven installation is needed

### 1. Start infrastructure

From the repository root:

```bash
docker compose up -d --wait postgres mailpit
```

Optional local services:

```bash
docker compose up -d keycloak   # external OIDC provider, http://localhost:8180
docker compose up -d redis      # reserved for future cache/pub-sub work
```

### 2. Run the API

```bash
cd apps/api
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Flyway applies all migrations on startup. The API listens on
`http://localhost:8080`.

| Service | Local address |
| --- | --- |
| REST API | http://localhost:8080 |
| Health | http://localhost:8080/actuator/health |
| Liveness / readiness | `/actuator/health/liveness`, `/actuator/health/readiness` |
| Mailpit inbox | http://localhost:8025 |
| PostgreSQL | `localhost:5432` (`nexus` / `nexus` / `nexus_local_dev`) |
| SMTP | `localhost:1025` |
| Keycloak (optional) | http://localhost:8180 (admin / admin) |
| Redis (optional) | `localhost:6379` |

### 3. Stop

```bash
docker compose down          # keeps named volumes
docker compose down -v       # also deletes local data
```

---

## Try the API

Register once, then log in. Use a fresh e-mail if the local database already
contains the example account.

```bash
API=http://localhost:8080

curl --fail-with-body -sS "$API/auth/register" \
  -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"Nexus-local-password-2026","displayName":"Local Developer"}'

curl --fail-with-body -sS "$API/auth/login" \
  -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"Nexus-local-password-2026"}'
```

The login response contains `accessToken`, `refreshToken` and their lifetimes.
Copy the access token:

```bash
TOKEN='<accessToken>'

curl --fail-with-body -sS "$API/me" \
  -H "Authorization: Bearer $TOKEN"

curl --fail-with-body -sS "$API/organizations" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"Engineering","slug":"engineering"}'
```

Use the returned organization `id` as `organizationId` in `POST /projects`,
with a `name` and a `key` such as `ENG`. Use the returned project `id` as
`projectId` in `POST /issues`, with a `title`.

To verify the e-mail locally, open Mailpit, copy the `token` query parameter
from the confirmation link, and send it to `POST /auth/verify-email`. The URLs
in account e-mails point to the planned browser client
(`NEXUS_APP_BASE_URL`, default `http://localhost:3000`).

### Session management

- Access token: JWT, 15 minutes by default.
- Refresh token: opaque, rotated on every use, 14-day sliding lifetime and a
  30-day absolute family lifetime.
- `POST /auth/refresh` with `{"refreshToken":"..."}` returns a **new pair**.
  Replace both stored values; never run two refreshes with the same token in
  parallel.
- `POST /auth/logout` with the same body revokes the whole session family.
- A password change, password reset or account deactivation revokes **all**
  refresh sessions. Already-issued access tokens remain valid until they
  expire (at most 15 minutes).

---

## Architecture

### System context

```mermaid
flowchart LR
    engineer["Engineer / Team Member"]
    admin["Organization Admin"]
    web["Web client<br/>(planned, apps/web)"]

    nexus["NEXUS API Core<br/>modular monolith"]
    pg[("PostgreSQL 16")]
    smtp["SMTP / Mailpit"]
    keycloak["External OIDC provider<br/>(Keycloak locally)"]
    redis[("Redis<br/>reserved")]
    future["RabbitMQ, notifications,<br/>observability stack, AI<br/>(planned)"]

    engineer --> web
    admin --> web
    web -->|"HTTPS / JSON"| nexus
    engineer -->|"HTTPS / JSON"| nexus
    admin -->|"HTTPS / JSON"| nexus

    nexus -->|"JDBC / Flyway"| pg
    nexus -->|"SMTP"| smtp
    nexus -->|"JWKS + RS256/ES256 access tokens"| keycloak
    nexus -.->|"future cache / pub-sub"| redis
    nexus -.->|"future events, notifications, telemetry"| future
```

### Runtime containers

```mermaid
flowchart TB
    subgraph compose["docker compose (local)"]
        postgres["postgres:16-alpine<br/>:5432"]
        mailpit["mailpit<br/>SMTP :1025 / UI :8025"]
        kc["keycloak 26.4.2<br/>:8180"]
        redis["redis:7-alpine<br/>:6379 (unused by code)"]
    end

    subgraph api["apps/api — one Spring Boot process"]
        webmvc["Spring MVC<br/>REST controllers"]
        security["JwtAuthenticationFilter<br/>deny-by-default"]
        app["Application services<br/>transactions"]
        domain["Domain model<br/>aggregates + rules"]
        jpa["Spring Data JPA<br/>adapters"]
        mail["TransactionalMailer<br/>after commit, async"]
        act["Actuator<br/>health + probes"]
    end

    webmvc --> security
    security --> app
    app --> domain
    app --> jpa
    jpa --> postgres
    app --> mail
    mail --> mailpit
    security -->|"HS256 (own) or RS256/ES256 (OIDC)"| kc
    api --- act
```

One deployable. ADR-001 deliberately rejects starting with microservices:
the contexts are separated by package boundaries and application-service
contracts, not by network hops. The first candidate for extraction is the
future notification/audit worker (Phase 5), not the core domain.

### Modular monolith and bounded contexts

```mermaid
flowchart TB
    subgraph contexts["com.nexus.api"]
        identity["identity"]
        organization["organization"]
        project["project"]
        issue["issue"]
        shared["shared<br/>(security, errors, pagination, mail)"]
    end

    organization -->|"UserDirectory<br/>(application query)"| identity
    project -->|"OrganizationAccessService"| organization
    project -->|"UserDirectory"| identity
    issue -->|"ProjectAccessService / ProjectRef"| project
    issue -->|"OrganizationAccessService"| organization
    issue -->|"UserDirectory"| identity

    identity -.->|"AccountDeactivationGuard port"| organization
    shared --- contexts
```

Each bounded context is a sibling package with the same internal shape:

```
<context>/
  domain/
    model/            aggregates and entities (minimal JPA annotations)
    valueobject/      Email, Slug, ProjectKey, ...
    event/            domain events
    repository/       repository interfaces (no Spring Data)
  application/
    command/          write commands
    query/            read models / queries
    service/          transactional use cases
    event/            integration events consumed by other contexts
  infrastructure/
    persistence/      Spring Data interfaces + *Adapter implementations
    security/         JWT/OIDC/password adapters
    messaging/        reserved
  interfaces/
    rest/             controllers, request/response DTOs, module advice
    websocket/        reserved
```

Rules enforced by `architecture.LayeringArchitectureTest` (ArchUnit):

1. `shared` depends on no bounded context.
2. `domain` imports no outer layer (no Spring Data, no infrastructure).
3. `application` imports no Spring Data and no infrastructure.
4. Spring Data lives only in `infrastructure/persistence`.
5. Domain repositories are interfaces; adapters implement them.
6. Contexts talk only through the other context's **application** services.
7. Other contexts reference aggregates by UUID, never by JPA relation.
8. Domain-event listeners must be `@TransactionalEventListener(AFTER_COMMIT)`;
   listeners that write use `REQUIRES_NEW` (ADR-008).

`architecture.OptimisticLockingArchitectureTest` additionally forbids
load-modify-save on `Issue` and requires every `@Modifying` issue query to
check and bump `version` (ADR-002).

### Layering and dependency rules

```mermaid
flowchart LR
    rest["interfaces/rest"] --> app["application"]
    app --> domain["domain"]
    infra["infrastructure"] --> domain
    infra -.->|"implements ports"| app
    rest --> shared["shared"]
    app --> shared
    domain --> shared
```

- Domain is framework-light: value objects and aggregates are testable with
  no Spring context.
- Application services own transactions and orchestration.
- Infrastructure adapts persistence, mail, JWT and OIDC.
- Controllers are thin: DTO → command/query → response, no business rules.

### Request pipeline and tenancy

The pipeline is **Authentication → Identity → Tenant → Authorization →
Resource**. A valid JWT proves identity, never membership.

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as JwtAuthenticationFilter
    participant Ctl as Controller
    participant A as Access service
    participant DB as PostgreSQL

    C->>F: HTTP + Authorization: Bearer ...
    F->>F: canonical path check
    alt invalid / expired token
        F-->>C: 401 invalid_token
    else no token and path not public
        F-->>C: 401 unauthenticated
    else valid token or public
        F->>Ctl: continue with principal
        Ctl->>A: getForMember / requirePermission
        A->>DB: load resource by id
        alt resource missing OR caller outside its tenant
            A-->>Ctl: AccessDenied (same exception)
            Ctl-->>C: 404 (same body as nonexistent)
        else access granted
            A->>A: TenantContext.enter(organizationId)
            A-->>Ctl: resource / ProjectRef
            Ctl->>DB: read or write
            Ctl-->>C: 200/201/204
        end
    end
    Note over F: finally: clear principal, tenant and MDC
```

Key properties:

- **Deny by default.** Only the exact public routes in
  `shared.security.PublicEndpoints` bypass authentication; unknown paths also
  return `401` so anonymous callers cannot map the API.
- **Canonical paths.** `..`, `;`, `//` and encoded separators are rejected
  with `400 malformed_request` before routing.
- **Tenant is never client-supplied.** No tenant header, no tenant claim. The
  tenant is the organization of the addressed resource, recorded in
  `TenantContext` only when `OrganizationAccessService` grants access.
- **One tenant per request.** Entering a second, different organization throws
  `IllegalStateException` — a cross-tenant code path fails loudly.
- **Uniform 404.** A resource the caller cannot see returns the same status,
  headers and body as a nonexistent one. A visible resource the role may not
  modify returns `403 forbidden`.
- **Thread-local hygiene.** Principal, tenant and MDC are cleared in the
  filter's `finally` block.

### Authentication and session flows

#### Local login and refresh

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant API as API
    participant DB as PostgreSQL

    C->>API: POST /auth/login {email,password}
    API->>DB: load user by normalized e-mail
    API->>API: exactly one BCrypt comparison<br/>(dummy hash when no user)
    API->>DB: lock user row, create refresh-token family
    API-->>C: access JWT (15 min) + opaque refresh token
    C->>API: POST /auth/refresh {refreshToken}
    API->>DB: lock user row, load token by SHA-256
    alt token is live
        API->>DB: mark rotated, insert successor
        API-->>C: new access token + new refresh token
    else token already rotated (reuse)
        API->>DB: revoke entire family
        API-->>C: 401 invalid_refresh_token
    end
```

Refresh tokens are opaque 256-bit secrets; only their SHA-256 is stored.
Families provide reuse detection: presenting an already-rotated token revokes
every token of that login session. Concurrent refreshes: exactly one wins.

#### External OIDC

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant IdP as External IdP (Keycloak)
    participant API as NEXUS
    participant DB as PostgreSQL

    C->>IdP: Authorization Code + PKCE
    IdP-->>C: access token (RS256/ES256)
    C->>API: Bearer <external access token>
    API->>API: read alg header, route to OIDC validator
    API->>IdP: fetch JWKS (cooldown-protected)
    API->>API: verify signature, iss, aud, exp, sub
    API->>DB: find link by (issuer, subject)
    alt linked user
        API-->>C: request proceeds as that user
    else first sign-in
        API->>API: require verified e-mail; refuse if a local account owns it
        API->>DB: create local user + external identity link
        API-->>C: request proceeds as the new user
    end
```

- One external provider at a time, enabled by `NEXUS_OIDC_ISSUER`.
- Algorithms are pinned per branch; an RS256 token can never reach the HMAC
  validator (algorithm-confusion defence).
- People are keyed by `(issuer, subject)`, never by e-mail. An external
  identity is **never** auto-linked to an existing local account by e-mail.
- Externally provisioned users get an unusable random password hash; password
  login is impossible until they set one through the reset flow.

---

## Domain model

```mermaid
erDiagram
    users ||--o{ organization_members : joins
    organizations ||--o{ organization_members : has
    roles ||--o{ organization_members : grants
    roles ||--o{ role_permissions : has
    permissions ||--o{ role_permissions : in

    organizations ||--o{ projects : owns
    projects ||--o{ project_members : has
    users ||--o{ project_members : joins

    projects ||--o{ issues : contains
    users ||--o{ issues : creates
    users ||--o{ issues : assigned

    issues ||--o{ issue_comments : has
    users ||--o{ issue_comments : writes

    projects ||--o{ issue_labels : defines
    issues ||--o{ issue_label_assignments : tagged
    issue_labels ||--o{ issue_label_assignments : applied

    users ||--o{ user_tokens : receives
    users ||--o{ refresh_tokens : owns
    users ||--o{ external_identities : links

    users {
        uuid id PK
        varchar email UK
        varchar password_hash
        varchar display_name
        boolean is_active
        timestamptz email_verified_at
        timestamptz password_changed_at
        bigint version
    }
    organizations {
        uuid id PK
        varchar name
        varchar slug UK
        bigint version
    }
    organization_members {
        uuid id PK
        uuid organization_id FK
        uuid user_id FK
        uuid role_id FK
    }
    projects {
        uuid id PK
        uuid organization_id FK
        varchar name
        varchar key
        varchar visibility
        int next_issue_number
        timestamptz archived_at
        bigint version
    }
    project_members {
        uuid id PK
        uuid project_id FK
        uuid user_id FK
    }
    issues {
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
    issue_comments {
        uuid id PK
        uuid issue_id FK
        uuid author_id FK
        text body
        bigint version
    }
    issue_labels {
        uuid id PK
        uuid project_id FK
        varchar name
        varchar color
        bigint version
    }
    user_tokens {
        uuid id PK
        uuid user_id FK
        varchar purpose
        varchar token_hash UK
        timestamptz expires_at
        timestamptz used_at
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK
        uuid family_id
        varchar token_hash UK
        timestamptz expires_at
        timestamptz family_expires_at
        timestamptz rotated_at
        timestamptz revoked_at
    }
    external_identities {
        uuid id PK
        uuid user_id FK
        varchar issuer
        varchar subject
    }
```

`audit_events` exists in the schema but no code writes to it yet (Phase 4).
`issue_assignees` was created in V1, never used, and dropped in V7 (ADR-006).

### Invariants worth knowing

- An organization always has at least one `OWNER`.
- An organization always has at least one member: its creator, in the same
  transaction.
- A project key is immutable and unique per organization.
- An issue number is unique per project and never reused.
- A trashed issue is invisible to everyone except project managers.
- An archived project is read-only for content; governance still works.
- An issue is never assigned to someone who cannot see its project.

---

## Business rules

### Identity

**Registration**

- E-mail is trimmed, lower-cased and syntactically validated.
- Password policy (ADR-007): NFC-normalized; at least 8 code points; at most
  72 UTF-8 bytes (BCrypt truncates beyond that); no emoji/pictographs; no
  invisible/control/format characters or special spaces; no leading/trailing
  space.
- A duplicate e-mail returns `409 email_already_in_use`. This is an accepted
  enumeration trade-off documented in ADR-019/ROADMAP 1.4.
- The creator is not automatically a member of anything; organizations are
  created explicitly.

**Login**

- Every failure path — malformed e-mail, unknown e-mail, inactive account,
  wrong password, over-long password — performs exactly one BCrypt comparison
  and returns the same `401 invalid_credentials`. No user enumeration, no
  timing oracle.
- A successful login locks the user row, rechecks `is_active`/version, then
  creates a new refresh-token family.

**Account lifecycle**

- E-mail verification tokens: 24 hours, single use, stored only as SHA-256.
- Password reset tokens: 30 minutes, single use, stored only as SHA-256.
- `POST /auth/password/forgot` always returns `202`, whether or not the
  address exists.
- Resetting a password also marks the e-mail verified (clicking the link
  proves inbox control).
- Changing a password or resetting it revokes every refresh session and
  invalidates pending reset tokens.
- Deactivation requires the current password and is blocked with
  `409 sole_owner` if the user is the only OWNER of any organization.
- Mail is sent **after commit**, asynchronously, via
  `shared.application.mail.TransactionalMailer`. A rolled-back transaction
  never sends a link to a token that does not exist.

### Organizations and RBAC

Roles and permissions are seeded by Flyway (V2/V4/V6). The database is the
source of truth; `OrganizationPermission` mirrors the codes and an integration
test keeps them in sync.

| Permission | Code | OWNER | ADMIN | MEMBER |
| --- | --- | :---: | :---: | :---: |
| Read members | `member.read` | ✅ | ✅ | ✅ |
| Create projects | `project.create` | ✅ | ✅ | — |
| Manage MEMBER/ADMIN | `member.manage` | ✅ | ✅ | — |
| Grant/revoke/remove OWNER | `owner.manage` | ✅ | — | — |
| Manage every project (incl. PRIVATE) | `project.manage` | ✅ | ✅ | — |

Membership rules:

- Creating an organization makes the creator its first `OWNER`.
- Adding an existing user by e-mail requires `member.manage`; adding an
  `OWNER` additionally requires `owner.manage`.
- Changing a role to or from `OWNER` requires `owner.manage`.
- Removing an `OWNER` requires `owner.manage`.
- Anyone may leave an organization (`DELETE` their own user id) without a
  permission check.
- Demoting, removing or leaving the last `OWNER` returns `409 last_owner`.
- The "at least one OWNER" invariant is checked **under a
  `SELECT ... FOR UPDATE` lock on the organization row**, and the caller's
  permissions are re-checked under that lock (ADR-013).
- Leaving the organization removes the user's project memberships and
  unassigns them from issues they can no longer see (AFTER_COMMIT
  reconciliation, ADR-015).

### Projects and visibility

- New projects default to `PRIVATE`; existing projects migrated to
  `ORGANIZATION` in V6 (nobody silently lost access).
- `ORGANIZATION`: every member of the owning organization sees the project and
  its issues.
- `PRIVATE`: only project members, plus organization OWNER/ADMIN
  (`project.manage`).
- The creator is inserted as a project member in the same transaction.
- Changing visibility, adding/removing other members, archiving and restoring
  require `project.manage`. Any project member may leave.
- Archived projects are read-only for content (issues, comments, labels) and
  hidden from the default listing; `?archived=true` lists them. Governance
  operations (members, visibility, restore) still work.
- Project keys are immutable: changing one would break every `KEY-123`
  already quoted elsewhere.

### Issues, keys and workflow

**Creation**

- Requires visibility of the project and a non-archived project.
- The project's `next_issue_number` is taken with one atomic
  `UPDATE ... RETURNING` in the same transaction as the insert. A rollback
  returns the number; failed creations leave no gaps.
- The human key is `<PROJECT_KEY>-<number>` (for example `ENG-42`). Lookup by
  key is scoped to an organization: `GET /organizations/{orgId}/issues/ENG-42`.
- Initial status is `BACKLOG`; priority defaults to `MEDIUM`.

**Workflow (ADR-015)**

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

- An illegal move returns `409 invalid_transition` with `currentStatus` and
  the `allowed` targets, so a UI can offer only legal moves.
- Staying in the same status is not a legal transition.
- The table lives only in `IssueStatusTransitions`; per-project workflows later
  change that one class, not its callers.

**Editing and assignment**

- Title, description and priority are partially editable; `null` means
  "unchanged", an empty description clears it.
- `PUT /issues/{id}/assignee` with `assigneeId: null` unassigns.
- An assignee must be able to see the project; otherwise
  `400 invalid_assignee`.
- Every mutation is a version-conditioned `UPDATE ... WHERE id = ? AND
  version = ?`. A stale `expectedVersion` returns `409 version_conflict` with
  the real `currentVersion`.
- Bulk updates bump `version` too, so a concurrent editor gets a conflict
  instead of silently overwriting.

**Trash (ADR-017)**

- `DELETE /issues/{id}?expectedVersion=...` requires `project.manage` and the
  current version.
- Trashed issues are invisible to everyone else: same `404` as nonexistent.
- Managers list them at `GET /projects/{id}/issues/trash` and restore with
  `POST /issues/{id}/restore`.
- Neither operation is allowed in an archived project (`409 project_archived`).
- Nothing is hard-deleted through the API.

### Comments and labels

**Comments**

- Anyone who can see the issue can read and add comments.
- Only the author edits, with `expectedVersion`; a stale version returns
  `409 version_conflict`.
- The author or a project manager (`project.manage`) deletes.
- Bodies are plain text, 1–10,000 characters, stored verbatim. The API never
  renders HTML; clients must escape.
- Comment operations are content writes: an archived project returns
  `409 project_archived`.

**Labels**

- Project managers curate the label set; names are unique per project
  case-insensitively (`Bug` and `bug` collide) and colours must be `#RRGGBB`.
- Anyone who can see an issue may attach/detach labels.
- Attach/detach are idempotent set operations (`ON CONFLICT DO NOTHING`), so
  concurrent label changes never conflict.
- A label id from another project is a plain `404 label_not_found`.
- Labels are batch-loaded per page (one query), never per issue.

### Cross-context consistency

Domain events are published in-process today and consumed only with
`@TransactionalEventListener` after commit (ADR-008):

| Event | Produced by | Consumed by |
| --- | --- | --- |
| `UserRegistered` | identity | — |
| `OrganizationCreated`, `MemberJoinedOrganization`, `MemberRoleChanged` | organization | — |
| `MemberRemovedFromOrganization` | organization | `AssigneeReconciliation` |
| `ProjectCreated`, `ProjectArchiveChanged` | project | — |
| `ProjectMembershipChanged`, `ProjectVisibilityChanged` | project | `AssigneeReconciliation` |
| `IssueCreated`, `IssueUpdated`, `IssueAssigned`, `IssueStatusChanged`, `IssueTrashChanged`, `CommentAdded` | issue | — |
| `AssigneeRemovedOnAccessLoss` | issue | — |

`AssigneeReconciliation` re-asks `ProjectAccessService.canSee` (the single
source of truth) after a user leaves the organization, is removed from a
project, or a project turns `PRIVATE`, then unassigns in a version-bumping
bulk update. A durable outbox arrives in Phase 5; until then a failed listener
is logged and the side effect is lost (the triggering write still commits).

---

## API reference

Base URL: `http://localhost:8080`. All bodies are JSON (`application/json`).

### Conventions

- Protected routes require `Authorization: Bearer <accessToken>`.
- Timestamps are ISO-8601 instants.
- IDs are UUIDs.
- Paginated collections return:

```json
{
  "items": [ ... ],
  "nextCursor": "eyJ2Ijoi..."
}
```

Pass `nextCursor` back as `?cursor=...` with the **same** sort and filters.
The cursor is opaque, fingerprinted and bound to the listing definition;
reusing it with different filters returns `400 invalid_cursor`. Default page
size is 20, maximum 100.

- Supported sorts: `createdAt`, `-createdAt` (default), `updatedAt`,
  `-updatedAt`.
- Issue listing filters: repeatable `status` and `priority`, plus
  `assigneeId`.

### Errors

All errors use the same shape:

```json
{
  "timestamp": "2026-11-24T13:00:00Z",
  "status": 409,
  "error": "version_conflict",
  "message": "This issue was modified by someone else since you last read it.",
  "currentVersion": 7
}
```

Validation failures add a deterministic, sorted list:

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

Clients must key on the stable `error` code, never on the prose. Messages are
always English (`spring.web.locale: en`), independent of the server locale or
`Accept-Language`.

| Status | When |
| --- | --- |
| `400` | Validation, malformed JSON, bad parameter, invalid cursor, domain rule. |
| `401` | Missing/invalid/expired token, invalid credentials, invalid refresh token. |
| `403` | Caller can see the resource but lacks the permission. |
| `404` | Resource does not exist **or** is not visible to the caller (uniform). |
| `405` | Method not allowed. |
| `406` | Only JSON responses are available. |
| `409` | Duplicate, version conflict, invalid transition, archived project, last owner, sole owner. |
| `415` | Unsupported content type. |
| `500` | Unexpected error; generic body, details only in server logs. |

Stable `error` codes include: `validation_failed`, `malformed_body`,
`malformed_request`, `invalid_parameter`, `missing_parameter`,
`invalid_request`, `invalid_password`, `invalid_credentials`,
`invalid_refresh_token`, `invalid_token`, `unauthenticated`, `forbidden`,
`invalid_cursor`, `slug_already_in_use`, `email_already_in_use`,
`email_already_verified`, `project_key_already_in_use`, `already_member`,
`already_project_member`, `last_owner`, `sole_owner`, `version_conflict`,
`invalid_transition`, `invalid_assignee`, `project_archived`,
`concurrent_update`, `label_name_taken`, `organization_not_found`,
`project_not_found`, `issue_not_found`, `member_not_found`,
`comment_not_found`, `label_not_found`, `user_not_found`.

### Endpoints

#### Authentication and account

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `POST` | `/auth/register` | public | Create an account. `201`. |
| `POST` | `/auth/login` | public | Access + refresh token pair. |
| `POST` | `/auth/refresh` | public | Rotate the refresh token, return a new pair. |
| `POST` | `/auth/logout` | public | Revoke the refresh token's family. `204`. |
| `POST` | `/auth/verify-email` | public | Consume an e-mail verification token. `204`. |
| `POST` | `/auth/password/forgot` | public | Request a reset link. Always `202`. |
| `POST` | `/auth/password/reset` | public | Consume a reset token and set a new password. `204`. |
| `GET` | `/me` | bearer | Current user profile. |
| `POST` | `/me/verify-email/resend` | bearer | Send a new verification link. `202`. |
| `POST` | `/me/password` | bearer | Change password (current password required). `204`. |
| `POST` | `/me/deactivate` | bearer | Deactivate account (current password required). `204`. |

#### Organizations

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/organizations` | authenticated | Create organization; caller becomes OWNER. |
| `GET` | `/organizations` | authenticated | List the caller's organizations. |
| `GET` | `/organizations/{id}` | member | Read one organization. |
| `GET` | `/organizations/{id}/members` | `member.read` | Paginated member list. |
| `POST` | `/organizations/{id}/members` | `member.manage` (+`owner.manage` for OWNER) | Add by e-mail. |
| `PATCH` | `/organizations/{id}/members/{userId}` | `member.manage` (+`owner.manage` for OWNER) | Change role. |
| `DELETE` | `/organizations/{id}/members/{userId}` | `member.manage`, or self to leave | Remove/leave. |

#### Projects

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/projects` | `project.create` | Create project. |
| `GET` | `/projects/{id}` | visibility | Read project. |
| `GET` | `/organizations/{id}/projects` | member | List projects; `?archived=true` for archived. |
| `PATCH` | `/projects/{id}/visibility` | `project.manage` | `ORGANIZATION` or `PRIVATE`. |
| `GET` | `/projects/{id}/members` | visibility | Paginated project members. |
| `POST` | `/projects/{id}/members` | `project.manage` | Add an organization member by e-mail. |
| `DELETE` | `/projects/{id}/members/{userId}` | `project.manage`, or self to leave | Remove/leave. |
| `POST` | `/projects/{id}/archive` | `project.manage` | Make read-only and hide by default. |
| `POST` | `/projects/{id}/restore` | `project.manage` | Restore. |

#### Issues

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/issues` | project visibility + not archived | Create issue. |
| `GET` | `/issues/{id}` | visibility | Read issue. |
| `GET` | `/organizations/{orgId}/issues/{key}` | visibility | Read by `KEY-123`. |
| `PATCH` | `/issues/{id}/status` | visibility + not archived | Change status; `expectedVersion`. |
| `PATCH` | `/issues/{id}` | visibility + not archived | Edit title/description/priority. |
| `PUT` | `/issues/{id}/assignee` | visibility + not archived | Assign/unassign. |
| `DELETE` | `/issues/{id}?expectedVersion=` | `project.manage` | Move to trash. |
| `POST` | `/issues/{id}/restore` | `project.manage` | Restore from trash. |
| `GET` | `/projects/{id}/issues` | visibility | Filter/sort/page issues. |
| `GET` | `/projects/{id}/issues/trash` | `project.manage` | Paginated trash. |

#### Comments

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `GET` | `/issues/{id}/comments` | visibility | Paginated comments. |
| `POST` | `/issues/{id}/comments` | visibility + not archived | Add comment. |
| `PATCH` | `/issues/{id}/comments/{commentId}` | author + `expectedVersion` | Edit body. |
| `DELETE` | `/issues/{id}/comments/{commentId}` | author or `project.manage` | Delete. |

#### Labels

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `GET` | `/projects/{id}/labels` | visibility | List project labels. |
| `POST` | `/projects/{id}/labels` | `project.manage` | Create label. |
| `PATCH` | `/projects/{id}/labels/{labelId}` | `project.manage` | Rename/recolour. |
| `DELETE` | `/projects/{id}/labels/{labelId}` | `project.manage` | Delete label. |
| `POST` | `/issues/{id}/labels/{labelId}` | visibility | Attach (idempotent). |
| `DELETE` | `/issues/{id}/labels/{labelId}` | visibility | Detach (idempotent). |

#### Platform

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `GET` | `/actuator/health` | public | Overall health. |
| `GET` | `/actuator/health/liveness` | public | Kubernetes liveness probe. |
| `GET` | `/actuator/health/readiness` | public | Kubernetes readiness probe. |

Every other actuator endpoint is not exposed.

### Examples

Create an organization, project and issue:

```bash
ORG=$(curl -sS "$API/organizations" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Engineering","slug":"engineering"}' | jq -r .id)

PROJECT=$(curl -sS "$API/projects" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"organizationId\":\"$ORG\",\"name\":\"Platform\",\"key\":\"ENG\",\"visibility\":\"PRIVATE\"}" | jq -r .id)

curl -sS "$API/issues" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"projectId\":\"$PROJECT\",\"title\":\"First issue\",\"priority\":\"HIGH\"}"
```

Change status with optimistic concurrency:

```bash
# Response includes "version": 0
curl -sS -X PATCH "$API/issues/$ISSUE/status" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"status":"TODO","expectedVersion":0}'

# A second client still sending 0 gets 409 with the real currentVersion.
```

Paginate:

```bash
curl -sS "$API/projects/$PROJECT/issues?status=TODO&status=IN_PROGRESS&sort=-createdAt&limit=20" \
  -H "Authorization: Bearer $TOKEN"
# use the returned nextCursor on the next request, with the same filters
```

---

## Security model

| Concern | Control |
| --- | --- |
| Authentication | Custom `JwtAuthenticationFilter`, deny-by-default allowlist, canonical-path check. |
| Access tokens | HS256 pinned both ways; `iss`, `aud`, `jti`, `iat`, `exp` required; 30 s skew; no PII in claims. |
| External tokens | RS256/ES256 only, JWKS with cooldown, `iss` + `aud` pinned; algorithm confusion prevented. |
| Refresh tokens | 256-bit opaque, SHA-256 at rest, rotation, family revocation on reuse, absolute family cap. |
| Account tokens | 256-bit opaque, SHA-256 at rest, single use via conditional `UPDATE`, short expiry. |
| Passwords | BCrypt; `PlainPassword` value object (NFC, 72-byte cap, character allowlist); never logged. |
| Login | One BCrypt comparison per path; uniform error; dummy hash at startup; row lock before session creation. |
| Tenant isolation | Tenant derived from the addressed resource; one per request; uniform 404; dedicated tenant-escape tests. |
| Authorization | Membership first, then permission (`404` vs `403`); permissions re-checked under the organization lock. |
| Secrets | Dev JWT secret refused outside `dev`/`test` by `JwtSecretGuard`; production must set `NEXUS_JWT_SECRET`. |
| Headers/logs | No secrets in `toString()`; MDC carries `traceId`, `spanId`, `user_id`, `tenant_id`. |
| Data exposure | Uniform error bodies; no framework/library messages; `fieldErrors` codes only. |
| Denial of service | Rate limiting and lockout are **not implemented yet** (ROADMAP 3.4 / Phase 7). |
| Transport | TLS termination is a deployment concern (Kubernetes/Terraform, Phase 12). |

The project does **not** use Spring Security's filter chain. Only
`spring-security-crypto` is on the classpath for BCrypt. This is a deliberate
Sprint 0 decision; adopting Spring Security is future work.

---

## Data, migrations and concurrency

- Schema is owned by Flyway (`apps/api/src/main/resources/db/migration`).
  Hibernate is `ddl-auto: validate` and never generates DDL.
- Migrations are append-only. Never edit an applied migration; add the next
  `V15__...`.
- Every concurrently edited aggregate has a `version` column.
- Unique constraints that map to a `409` are translated **by constraint name**
  and SQLState `23505` in the repository adapter (`saveAndFlush` + 
  `UniqueConstraints`). Other integrity violations stay a loud `500`.
- Listings use keyset pagination with composite `(owner, timestamp, id)`
  indexes. `OFFSET` is never used.
- `EXPLAIN` assertions in `ListingIntegrationTest` prove index seeks and no
  sort for the supported listings.
- Issue numbers use `UPDATE projects SET next_issue_number = next_issue_number
  + 1 ... RETURNING` in the same transaction as the insert. No `max + 1`.
- Issue mutations are conditional updates; the persistence context is cleared
  after a bulk update so a 409 reports the real current version.
- Set-like relations (labels) use idempotent `ON CONFLICT DO NOTHING`.
- Invariants spanning rows (last OWNER) use `SELECT ... FOR UPDATE` on the
  aggregate root and re-check permissions under the lock.

### Migration history

| Version | What it adds |
| --- | --- |
| `V1` | Baseline: users, organizations, roles, permissions, members, projects, issues, comments, labels, audit. |
| `V2` | Seed `OWNER`, `ADMIN`, `MEMBER` roles. |
| `V3` | Composite keyset indexes; drops redundant single-column indexes. |
| `V4` | Seed permissions and the role → permission matrix. |
| `V5` | Member listing index. |
| `V6` | Project visibility (`ORGANIZATION`/`PRIVATE`) + `project.manage`. |
| `V7` | Drop the unused `issue_assignees` table. |
| `V8` | Comment version + listing index; case-insensitive label names; colour check. |
| `V9` | `projects.archived_at`, `issues.deleted_at/deleted_by`. |
| `V10` | Issue numbers, per-project counter, backfill, uniqueness. |
| `V11` | Account tokens (verification/reset), e-mail-verified and password-changed timestamps. |
| `V12` | Refresh-token families. |
| `V13` | External identities keyed by `(issuer, subject)`. |
| `V14` | Label version. |

---

## Configuration

Defaults are in `apps/api/src/main/resources/application.yml`; the `docker`
profile overrides hostnames in `application-docker.yml`.

| Variable | Default | Notes |
| --- | --- | --- |
| `NEXUS_JWT_SECRET` | dev-only value | **Required** outside `dev`/`test`; at least 32 bytes. |
| `NEXUS_JWT_EXPIRATION_MINUTES` | `15` | Access-token lifetime. |
| `NEXUS_OIDC_ISSUER` | empty | Enables external OIDC when set. |
| `NEXUS_OIDC_AUDIENCE` | `nexus-api` | Required `aud` on external tokens. |
| `NEXUS_OIDC_JWKS_URI` | empty | HTTPS (HTTP only for loopback/compose with `allow-http-jwks`). |
| `NEXUS_MAIL_HOST` / `NEXUS_MAIL_PORT` | `localhost` / `1025` | SMTP relay. |
| `NEXUS_MAIL_FROM` | `Nexus <no-reply@nexus.local>` | From address. |
| `NEXUS_APP_BASE_URL` | `http://localhost:3000` | Base URL used in e-mail links. |
| `NEXUS_OTLP_METRICS_EXPORT` | `false` | OTLP metric push; no collector in compose yet. |
| `NVD_API_KEY` | — | CI secret for the OWASP dependency scan. |
| `SPRING_PROFILES_ACTIVE` | none | `dev` allows the dev JWT secret; `docker` requires a real one. |

Profiles:

- **no profile / `dev`** — local defaults; dev JWT secret allowed; Flyway on.
- **`test`** — used by the integration suite; Testcontainers Postgres.
- **`docker`** — compose hostnames; dev JWT secret **refused**; Keycloak
  defaults; HTTP JWKS allowed only inside the compose network.

---

## Observability

- **Health**: only `health` is exposed; liveness/readiness probes enabled.
- **Logs**: pattern includes `traceId`, `spanId`, `user_id` and `tenant_id`.
- **Metrics**: Micrometer + Prometheus registry; only health is exposed on the
  public port for now. Metrics are recorded even though the scrape endpoint is
  not exposed (Phase 9 moves it to a separate management port).
- **Tracing**: OpenTelemetry bridge with 100% sampling locally; OTLP export is
  disabled until a collector exists. Enabling it is a matter of setting the
  endpoint (see comments in `application.yml`).
- **Errors**: framework exceptions, module domain exceptions and the global
  fallback are ordered explicitly; server-side logs keep the stack trace, the
  client gets a stable code and English message.

---

## Testing and CI

### Test strategy

| Layer | What it covers | How to run |
| --- | --- | --- |
| Unit | Domain rules, value objects, application services with Mockito, ArchUnit rules and their self-tests. | `./mvnw -B test -Dgroups='!integration'` |
| Integration | Real Spring context, real Tomcat where relevant, Testcontainers PostgreSQL, Mailpit, concurrency, tenant escapes, SQL/EXPLAIN assertions. | `./mvnw -B verify -Dgroups=integration` |
| Architecture | Layering, AFTER_COMMIT listeners, optimistic-locking discipline. | Part of the unit suite. |

The suite deliberately includes:

- tenant-escape tests with a caller from a **different real organization**
  (byte-identical 404, untouched database, wrong-input variants);
- optimistic-locking races over real HTTP and Postgres;
- issue-number and label concurrency;
- last-OWNER concurrency;
- duplicate-registration races;
- login timing;
- real-Tomcat path-bypass tests;
- mail-after-commit and rollback tests.

**Verified on 2026-11-24:** `./mvnw -B clean test -Dgroups='!integration'`
→ **233 tests, 0 failures, 0 errors**. The integration suite requires Docker;
run it locally or in CI before claiming a change is done.

Always use `./mvnw clean ...` when verifying: the IDE's Java extension writes
`.class` files into `target/` and Maven's incremental build can otherwise skip
compilation (a false "it compiles").

### CI (GitHub Actions)

`.github/workflows/ci.yml` runs, on pushes and PRs to `main`/`develop`:

1. **Compile** — `./mvnw -B -q compile`
2. **Lint** — Checkstyle (gating)
3. **Unit tests** — `-Dgroups='!integration'`
4. **Integration tests** — `verify -Dgroups=integration` (Testcontainers)
5. **Security scan** — OWASP dependency-check at CVSS ≥ 7, with an NVD cache
6. **Build** — package, plus a Docker image build on `main`

`.github/workflows/pr-title.yml` enforces Conventional Commits on the PR
title (the repo uses squash merges, so the PR title becomes the commit
message).

---

## Project status and roadmap

Implemented (verified by code and tests):

- **Phase 0** — build, run, CI, dependency policy, Spring Boot 4.2 migration.
- **Phase 1** — deny-by-default auth, error contract, race-safe duplicates,
  login timing, password policy, domain-event guard, architecture tests,
  tenant tests, optimistic-locking guard, Redis removal.
- **Phase 2** — keyset pagination, organization RBAC, project visibility,
  issue editing/workflow, comments/labels, archive/trash, issue keys, account
  lifecycle, `ProjectRef` cross-context summary.
- **Phase 3.1–3.3** — refresh tokens, OIDC Resource Server, tenant context.

Next, in roadmap order:

1. **3.4** Rate limiting and lockout for `/auth/*`.
2. **Phase 4** Audit log over `audit_events`.
3. **Phase 5** Transactional outbox + RabbitMQ, idempotency, notifications.
4. **Phase 6** WebSocket gateway and cache.
5. **Phases 7–14** Rate limiting at scale, operations domain, observability
   stack, AI tool-calling, frontend, Kubernetes/Terraform, load/chaos,
   continuous documentation.

See [`docs/ROADMAP.md`](docs/ROADMAP.md) for the itemized list and acceptance
notes.

---

## Architecture decision records

All significant decisions live in [`docs/adr`](docs/adr). Start with:

| ADR | Decision |
| --- | --- |
| [001](docs/adr/ADR-001-modular-monolith.md) | Modular monolith, not microservices. |
| [002](docs/adr/ADR-002-optimistic-locking-conditional-update.md) | Optimistic locking via version-conditioned `UPDATE`. |
| [005](docs/adr/ADR-005-deny-by-default-authentication.md) | Deny-by-default authentication via an allowlist. |
| [007](docs/adr/ADR-007-password-policy.md) | Password policy: NFC, 72 bytes, no emoji/invisible characters. |
| [008](docs/adr/ADR-008-domain-event-listeners-after-commit.md) | Domain-event listeners run after commit. |
| [009](docs/adr/ADR-009-jwt-hygiene.md) | JWT hygiene: HS256 pinned, no PII, guarded dev secret. |
| [010](docs/adr/ADR-010-validation-error-contract.md) | Stable error codes, English text, deterministic validation list. |
| [011](docs/adr/ADR-011-spring-boot-4-2.md) | Spring Boot 4.2 / Framework 7 / Hibernate 7 / Jackson 3. |
| [012](docs/adr/ADR-012-keyset-pagination.md) | Keyset pagination, composite indexes, opaque cursor. |
| [013](docs/adr/ADR-013-organization-rbac.md) | RBAC: explicit guard, DB-seeded matrix, row lock for last OWNER. |
| [014](docs/adr/ADR-014-project-visibility.md) | Per-project `ORGANIZATION`/`PRIVATE` visibility. |
| [015](docs/adr/ADR-015-issue-workflow-and-editing.md) | Fixed workflow, single assignee, versioned edits. |
| [016](docs/adr/ADR-016-comments-and-labels.md) | Comments and labels, plain text, idempotent set membership. |
| [017](docs/adr/ADR-017-archive-and-trash.md) | Archive projects, trash issues; nothing irreversible. |
| [018](docs/adr/ADR-018-issue-keys.md) | Per-project issue counter in the insert transaction. |
| [019](docs/adr/ADR-019-account-tokens-and-mail.md) | Single-use hashed account tokens, mail after commit. |
| [020](docs/adr/ADR-020-refresh-tokens.md) | Opaque rotating refresh tokens with family revocation. |
| [021](docs/adr/ADR-021-oidc-resource-server.md) | External OIDC Resource Server, JIT provisioning, no e-mail linking. |
| [022](docs/adr/ADR-022-tenant-context.md) | Tenant context from the addressed resource, one per request. |

---

## Known gaps and review notes

Honest list of what is **not** done or is currently inconsistent. These are
documentation/quality items, not hidden behaviour changes.

**Functional gaps**

- No rate limiting or brute-force lockout on `/auth/*` (ROADMAP 3.4 / Phase 7).
- No audit log writer, outbox, broker, notifications, WebSocket, cache,
  deployments, incidents, teams, automations or AI (Phases 4–10).
- No OpenAPI/springdoc spec committed yet (ROADMAP 12.1).
- No frontend (`apps/web` is intentionally empty).
- No Kubernetes/Terraform/load/chaos artefacts yet.
- Access tokens are not individually revoked; only refresh sessions are.
  A deactivated user's already-issued access token remains valid until it
  expires, except on endpoints that reload the user (`GET /me`).
- Registration still reveals an existing e-mail through `409`
  (`email_already_in_use`), an accepted trade-off documented in ADR-019.

**Documentation staleness found during the review**

- `docs/architecture/system-context.md` still describes Sprint 0: it says
  permissions and project membership are not enforced, and shows Redis as an
  active dependency. Both are outdated (ADR-013/014/022, ADR-006).
- `docs/ROADMAP.md` item **3.3** is still unchecked although the tenant
  context is implemented (commit `c3d12f2`, ADR-022).
- Several Javadocs predate later phases and now understate the code:
  `ProjectAccessService` ("org-membership only"), `IssueStatus` ("no
  transition rules yet"), `JwtTokenIssuer` ("no refresh token / `/auth/refresh`
  stub"), `OrganizationAccessService` ("permissions not enforced"),
  `ProjectMember` ("not yet enforced"), `Role` ("permissions not enforced")
  and `AuthenticatedPrincipal` ("tenant resolution is next"). The behaviour is
  correct; the comments are stale.

**Small code-quality observations**

- `Email`, `Slug` and `ProjectKey` call `toLowerCase()` / `toUpperCase()`
  **without `Locale.ROOT`**, contrary to the project's own rule. This passes
  on a `pt_BR` machine but breaks under a Turkish default locale (`I` → `ı`,
  `i` → `İ`). Fix: pass `Locale.ROOT`.
- `ProjectAccessService.requireWritable` loads the project and then calls
  `requireActive`, which loads it again. It can check `project.isArchived()`
  directly and save one query.
- `CommentService.delete` intentionally has no version check; deleting a
  comment is idempotent-ish and moderation should not fail on a concurrent
  edit. This is a design choice, not an oversight, but worth stating.

---

## Contributing and license

- Read [`CONTRIBUTING.md`](CONTRIBUTING.md) for branches, commit style and the
  review workflow.
- Every change is measured against
  [`docs/architecture/definition-of-done.md`](docs/architecture/definition-of-done.md):
  code, unit + integration tests, API docs, logging, metrics, tracing,
  security, error handling, migration, ADR/docs, CI, performance.
- Report vulnerabilities according to [`SECURITY.md`](SECURITY.md).
- License: [MIT](LICENSE).
