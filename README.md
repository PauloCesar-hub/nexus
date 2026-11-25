<p align="center">
  <img src="docs/assets/nexus-banner.svg" alt="NEXUS — Distributed Engineering &amp; Operations Platform" width="100%">
</p>

<p align="center">
  <a href="https://github.com/PauloCesar-hub/nexus/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/badge/CI-compile%20%C2%B7%20lint%20%C2%B7%20unit%20%C2%B7%20integration%20%C2%B7%20owasp-0f172a?style=flat-square"></a>
  <img alt="Java" src="https://img.shields.io/badge/Java-25-0f172a?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-4.2-0f172a?style=flat-square&logo=springboot&logoColor=white">
  <img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-16-0f172a?style=flat-square&logo=postgresql&logoColor=white">
  <img alt="RabbitMQ" src="https://img.shields.io/badge/RabbitMQ-4.1-0f172a?style=flat-square&logo=rabbitmq&logoColor=white">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-0f172a?style=flat-square">
  <img alt="License" src="https://img.shields.io/badge/license-proprietary%20%7C%20all%20rights%20reserved-0f172a?style=flat-square">
</p>

# NEXUS

NEXUS is a **multi-tenant engineering & operations platform**. Today it is a
REST API where a team can create an **organization**, open **projects**, track
**issues** with human keys (`ENG-42`), discuss them in **comments**, tag them
with **labels**, and later read an **append-only audit trail** of everything
that happened inside the organization.

It is deliberately built as a **modular monolith** (ADR-001): one deployable,
one database, five bounded contexts separated by package boundaries and
application-service contracts — not by network hops. The eventing layer (audit,
outbox, broker) exists to make cross-context reactions survive crashes without
turning the domain into a distributed system.

Everything below describes **what the code actually does**, and the last section
is an honest list of what it does not do yet.

<br>

| | |
|---|---|
| **Stack** | Java 25 · Spring Boot 4.2 (Framework 7, Hibernate 7, Jackson 3) · PostgreSQL 16 · Flyway · RabbitMQ 4.1 |
| **Shape** | Modular monolith, 5 bounded contexts + shared kernel |
| **Delivery** | Docker Compose locally, Docker image in CI, GitHub Actions (compile, Checkstyle, unit, integration, OWASP) |
| **Verification** | 246 unit/architecture tests green on JDK 25; 184 integration tests green on Testcontainers PostgreSQL (the in-progress 5.2 broker test aborts the run — [details](#testing)) |

---

## Table of contents

- [What it does today](#what-it-does-today)
- [Quick start](#quick-start)
- [A five-minute tour](#a-five-minute-tour)
- [Architecture](#architecture)
  - [System context](#system-context)
  - [Deployment view](#deployment-view)
  - [Bounded contexts and their contracts](#bounded-contexts-and-their-contracts)
  - [Layering rules](#layering-rules)
  - [Life of a request](#life-of-a-request)
  - [Tenancy](#tenancy)
- [Authentication and sessions](#authentication-and-sessions)
  - [Login, with throttling](#login-with-throttling)
  - [Refresh tokens](#refresh-tokens)
  - [External OIDC](#external-oidc)
- [Domain model](#domain-model)
- [Business rules](#business-rules)
  - [Identity](#identity)
  - [Organizations and RBAC](#organizations-and-rbac)
  - [Projects and visibility](#projects-and-visibility)
  - [Issues, keys and workflow](#issues-keys-and-workflow)
  - [Comments and labels](#comments-and-labels)
  - [Archive and trash](#archive-and-trash)
- [Event-driven core](#event-driven-core)
  - [The write path](#the-write-path)
  - [Audit trail](#audit-trail)
  - [Transactional outbox](#transactional-outbox)
  - [Broker transport](#broker-transport-in-progress)
- [API reference](#api-reference)
- [Errors, pagination and concurrency](#errors-pagination-and-concurrency)
- [Security model](#security-model)
- [Data and migrations](#data-and-migrations)
- [Configuration](#configuration)
- [Observability](#observability)
- [Testing](#testing)
- [Continuous integration](#continuous-integration)
- [Roadmap](#roadmap)
- [Architecture decision records](#architecture-decision-records)
- [Known gaps and review notes](#known-gaps-and-review-notes)
- [Contributing](#contributing)

---

## What it does today

```mermaid
flowchart LR
    subgraph now["Implemented and tested"]
        direction TB
        a1["accounts: register · login · refresh · logout<br/>verify e-mail · reset/change password · deactivate"]
        a2["organizations: create · members · roles<br/>OWNER / ADMIN / MEMBER"]
        a3["projects: ORGANIZATION or PRIVATE<br/>members · archive / restore"]
        a4["issues: keys · workflow · edit · assign<br/>trash / restore · comments · labels"]
        a5["audit: 34 event types · append-only<br/>filtered keyset listing"]
        a6["platform: outbox · relay · retry · dead letters<br/>RabbitMQ topology"]
        a7["identity hardening: per-account throttle<br/>per-IP limits · OIDC resource server"]
    end

    subgraph later["Deliberately later (docs/ROADMAP.md)"]
        direction TB
        b1["notification context"]
        b2["WebSocket + Redis fan-out"]
        b3["deployments · incidents · teams"]
        b4["observability stack"]
        b5["AI tool-calling"]
        b6["web client"]
        b7["Kubernetes · Terraform · load & chaos"]
    end

    now -.->|"same ADR process"| later
```

| Area | Capability |
| --- | --- |
| **Accounts** | Register, login, refresh, logout, profile, e-mail verification, forgot/reset password, change password, deactivate. 15-minute access tokens + rotating refresh tokens. |
| **External identity** | One external OIDC provider (Keycloak in compose) accepted as a Resource Server, JIT provisioning keyed by `(issuer, subject)`. |
| **Organizations** | Create, list yours, read, manage members, roles and permissions, leave; last-OWNER invariant under a row lock. |
| **Projects** | Create with a key, choose visibility (`ORGANIZATION` / `PRIVATE`), manage members, archive/restore. |
| **Issues** | Human keys, filters + keyset listings, partial edits, single assignee, fixed workflow, trash/restore, comments, labels. |
| **Automations** | Trigger -> condition -> action over closed enums; exactly once per (automation, event); acyclic by construction (a test walks the graph). |
| **Teams** | Named groups of organization members (`team.manage`); idempotent membership; leaving the organization removes you from its teams in the same transaction. |
| **Incidents** | `INCIDENT-n` keys, strict workflow with version checks, full timeline with notes, alert rules that open incidents from metric samples (one unresolved per rule, under a row lock). |
| **Deployments** | Request -> outbox -> RabbitMQ -> worker; build, test, deploy, verify, automatic rollback to the last good release; one in flight per environment; timeline + audit (simulated executor). |
| **Environments** | Per-project deployment targets (`production`, `staging-eu`...) with a tier; unique slugs, version-checked edits, archive/restore (Phase 8). |
| **Audit** | Every state-changing action is recorded in the same transaction; the table refuses `UPDATE`, `DELETE`, `TRUNCATE`. |
| **Events** | Integration events are written to an outbox in the business transaction and delivered at least once by a polling relay. |
| **Platform** | Flyway-owned schema, health probes, structured logs (`trace_id`, `user_id`, `tenant_id`), 246 unit/architecture tests, honest integration suite. |

---

## Quick start

**Prerequisites:** JDK **25**, Docker with Compose, and network access on the
first run (Maven dependencies, Docker images). The Maven Wrapper is committed —
no separate Maven needed.

```bash
# 1. infrastructure
docker compose up -d --wait postgres mailpit rabbitmq

# 2. the API
cd apps/api
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Flyway applies `V1` … `V19` on startup; the API listens on
`http://localhost:8080`.

| Service | Address | Credentials |
| --- | --- | --- |
| REST API | http://localhost:8080 | — |
| Health / liveness / readiness | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | public |
| Mailpit (all outgoing mail) | http://localhost:8025 | — |
| PostgreSQL | `localhost:5432` | `nexus` / `nexus` / `nexus_local_dev` |
| SMTP | `localhost:1025` | — |
| RabbitMQ AMQP / management | `5672` / http://localhost:15672 | `nexus` / `nexus_local_dev` |
| Keycloak (optional OIDC) | http://localhost:8180 | `admin` / `admin` |
| Redis (optional, unused by code) | `localhost:6379` | — |

Start the optional pieces when you need them:

```bash
docker compose up -d keycloak     # OIDC provider, realm "nexus" pre-imported
docker compose up -d redis        # reserved for Phase 6/7, no code uses it yet
```

Stop with `docker compose down` (keeps volumes) or `docker compose down -v`
(deletes local data).

> **Profiles.** Only an explicit `dev` or `test` profile accepts the committed
> dev JWT secret. No profile, or any other profile (`docker`, `prod`, …),
> **refuses to boot** unless `NEXUS_JWT_SECRET` is set (ADR-009).

---

## A five-minute tour

```bash
API=http://localhost:8080

# 1. register (password policy: >= 8 chars, <= 72 bytes, no emoji)
curl -sS "$API/auth/register" -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"Nexus-local-password-2026","displayName":"Local Dev"}'

# 2. login -> accessToken (15 min) + refreshToken (rotating)
TOKEN=$(curl -sS "$API/auth/login" -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"Nexus-local-password-2026"}' | jq -r .accessToken)

# 3. who am I
curl -sS "$API/me" -H "Authorization: Bearer $TOKEN"

# 4. organization (you become its first OWNER)
ORG=$(curl -sS -X POST "$API/organizations" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Engineering","slug":"engineering"}' | jq -r .id)

# 5. project (PRIVATE by default, key is immutable)
PROJECT=$(curl -sS -X POST "$API/projects" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"organizationId\":\"$ORG\",\"name\":\"Platform\",\"key\":\"ENG\",\"description\":\"API core\"}" | jq -r .id)

# 6. issue -> key ENG-1, status BACKLOG
curl -sS -X POST "$API/issues" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"projectId\":\"$PROJECT\",\"title\":\"First issue\",\"priority\":\"HIGH\"}"

# 7. the trail already has entries (ORGANIZATION_CREATED, PROJECT_CREATED, ISSUE_CREATED)
curl -sS "$API/organizations/$ORG/audit-events?limit=10" -H "Authorization: Bearer $TOKEN"
```

Business rules you will meet immediately:

```bash
# version-conditioned status change (a stale version = 409 + the real currentVersion)
curl -sS -X PATCH "$API/issues/$ISSUE/status" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"status":"TODO","expectedVersion":0}'

# keyset pagination: pass the returned nextCursor back with the SAME filters
curl -sS "$API/projects/$PROJECT/issues?status=TODO&status=IN_PROGRESS&sort=-createdAt&limit=20" \
  -H "Authorization: Bearer $TOKEN"
```

Verifying the e-mail locally: open Mailpit at `:8025`, copy the `token` query
parameter from the confirmation link, and `POST /auth/verify-email` with
`{"token":"..."}`. Links point at `NEXUS_APP_BASE_URL` (default
`http://localhost:3000`, the planned web client).

---

## Architecture

### System context

```mermaid
flowchart TB
    engineer(["Engineer / Team Member"])
    admin(["Organization Owner / Admin"])
    auditor(["Compliance reader"])

    subgraph nexus["NEXUS API Core — one Spring Boot process"]
        api["REST / JSON<br/>deny-by-default"]
        domain["5 bounded contexts<br/>+ shared kernel"]
        relay["outbox relay<br/>+ audit recorder"]
        api --> domain --> relay
    end

    pg[("PostgreSQL 16<br/>schema owned by Flyway")]
    mq["RabbitMQ 4.1<br/>topic exchange nexus.events"]
    mail["SMTP / Mailpit<br/>account e-mails"]
    idp["External OIDC IdP<br/>(Keycloak locally)"]
    redis[("Redis 7<br/>reserved")]
    obs["OTel Collector · Prometheus<br/>Grafana · Loki · Tempo<br/>(planned)"]

    engineer -->|"HTTPS + Bearer JWT"| api
    admin -->|"HTTPS + Bearer JWT"| api
    auditor -->|"audit.read"| api

    domain -->|"JDBC, one transaction per request"| pg
    relay -->|"publish with confirms"| mq
    domain -->|"after commit, async"| mail
    api -->|"JWKS, RS256/ES256 only"| idp
    nexus -.->|"Phase 6/7: cache, pub/sub, distributed limits"| redis
    nexus -.->|"Phase 9"| obs
```

### Deployment view

```mermaid
flowchart TB
    subgraph compose["docker compose (local)"]
        direction LR
        postgres[("postgres:16-alpine<br/>:5432")]
        mailpit["mailpit<br/>SMTP :1025 · UI :8025"]
        rabbit["rabbitmq:4.1.4-management<br/>:5672 · UI :15672"]
        kc["keycloak 26.4.2<br/>:8180"]
        redis["redis:7-alpine<br/>:6379"]
    end

    subgraph process["apps/api — one JVM"]
        direction TB
        filters["AuthRateLimitFilter → JwtAuthenticationFilter"]
        mvc["Controllers + module advices"]
        services["Application services (@Transactional)"]
        listeners["BEFORE_COMMIT: AuditRecorder, OutboxWriter"]
        outboxrelay["OutboxRelay (@Scheduled, 500 ms)"]
        broker["RabbitEventBroker (publisher confirms)"]
        mailer["TransactionalMailer (async, after commit)"]
        jpa["Spring Data JPA adapters"]
    end

    filters --> mvc --> services
    services --> jpa --> postgres
    services --> listeners
    services --> mailer --> mailpit
    listeners --> postgres
    outboxrelay -->|"claim + deliver"| postgres
    outboxrelay --> broker --> rabbit
    filters -->|"JWKS"| kc
    process -.->|"not wired yet"| redis
```

One deployable, one schema. The first extraction candidate (per ADR-001) is a
future worker/notification process, not the domain.

### Bounded contexts and their contracts

```mermaid
flowchart LR
    subgraph ctx["com.nexus.api"]
        direction TB
        ID["identity<br/><i>accounts, tokens, OIDC</i>"]
        ORG["organization<br/><i>members, roles, permissions</i>"]
        PRJ["project<br/><i>visibility, members, archive</i>"]
        ISS["issue<br/><i>workflow, comments, labels</i>"]
        DEP["deployment<br/><i>environments, deployments</i>"]
        INC["incident<br/><i>incidents, alert rules</i>"]
        TEAM["team<br/><i>teams, members</i>"]
        AUTO["automation<br/><i>rules, runs</i>"]
        AUD["audit<br/><i>append-only trail, read API</i>"]
        SH["shared<br/><i>security, pagination, errors, mail, outbox</i>"]
    end

    ORG -->|"UserDirectory (query)"| ID
    PRJ -->|"UserDirectory"| ID
    PRJ -->|"OrganizationAccessService"| ORG
    ISS -->|"UserDirectory"| ID
    DEP -->|"ProjectAccessService → ProjectRef"| PRJ
    INC -->|"ProjectAccessService → ProjectRef"| PRJ
    INC -->|"EnvironmentService.belongsTo"| DEP
    TEAM -->|"OrganizationAccessService"| ORG
    AUTO -->|"IncidentService (system path)"| INC
    AUTO -->|"ProjectAccessService"| PRJ
    TEAM -->|"UserDirectory"| ID
    ISS -->|"OrganizationAccessService"| ORG
    ISS -->|"ProjectAccessService → ProjectRef"| PRJ
    ISS -->|"ProjectAccessService.canSee"| PRJ
    AUD -->|"AuditEventRepository, TenantContext"| SH
    ID --> SH
    ORG --> SH
    PRJ --> SH
    ISS --> SH
    ID -.->|"AccountDeactivationGuard (port)"| ORG
    AUD -.->|"consumes 30 integration events"| SH
```

Rules that make the picture true, each enforced by an ArchUnit test:

1. `shared` depends on **no** bounded context.
2. `domain` imports nothing from `application`, `infrastructure` or `interfaces`.
3. `application` never touches Spring Data or `infrastructure`.
4. Spring Data repositories exist only in `infrastructure/persistence`.
5. Domain repositories are interfaces; adapters implement them.
6. A context talks to another **only** through the other's application services.
7. Aggregates in another context are referenced by **UUID**, never by JPA relation.
8. Cross-context consumption happens only through `application.event`
   (integration events), never `domain.event`.
9. Two sanctioned `BEFORE_COMMIT` listeners exist: `audit.application` and
   `shared.infrastructure.outbox`.

Dependency inversion where the arrow would otherwise be circular:
`identity` defines `AccountDeactivationGuard`; `organization` implements it
(`SoleOwnerDeactivationGuard`), because "are you the last OWNER anywhere?" is an
organization question.

### Layering rules

```mermaid
flowchart TB
    subgraph layer1["interfaces"]
        rest["rest: controllers, DTOs, module advice"]
        ws["websocket (reserved)"]
    end
    subgraph layer2["application"]
        cmd["command / query"]
        svc["service: transactions, orchestration"]
        evt["event: integration events"]
    end
    subgraph layer3["domain"]
        model["model: aggregates, entities"]
        vo["valueobject: Email, Slug, ProjectKey, PlainPassword"]
        repo["repository: interfaces only"]
    end
    subgraph layer4["infrastructure"]
        pers["persistence: JPA + *Adapter"]
        sec["security: JWT, OIDC, BCrypt, limits"]
        msg["messaging: outbox, RabbitMQ"]
    end

    rest --> svc
    rest --> cmd
    svc --> model
    svc --> repo
    svc --> vo
    pers -.->|implements| repo
    sec -.->|implements| layer2
    msg -.->|implements| layer2
```

The domain is framework-light: value objects and state machines are testable
without Spring. Controllers are thin: DTO → command/query → response, no rules.

### Life of a request

The pipeline is **authentication → identity → tenant → authorization →
resource**. A valid JWT proves *who*, never *membership*.

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant R as AuthRateLimitFilter
    participant F as JwtAuthenticationFilter
    participant Ctl as Controller
    participant A as Access service
    participant U as Use case
    participant DB as PostgreSQL

    Note over R,F: order: AuthRateLimitFilter (public auth routes only)<br/>then JwtAuthenticationFilter (everything else)

    C->>F: GET /issues/{id} + Bearer JWT
    F->>F: canonical path? token valid? path public?
    alt invalid token
        F-->>C: 401 invalid_token
    else not public and no token
        F-->>C: 401 unauthenticated
    else authenticated
        F->>Ctl: principal in CurrentPrincipalHolder
        Ctl->>A: getForMember(issueId, callerId)
        A->>DB: load issue → project → organization
        alt not visible to this caller
            A-->>Ctl: AccessDenied
            Ctl-->>C: 404 — byte-identical to "does not exist"
        else visible
            A->>A: TenantContext.enter(organizationId)
            Ctl->>U: execute
            U->>DB: read / versioned write
            U-->>C: 200 / 201 / 204
        end
    end
    Note over F: finally: clear principal, tenant and MDC
```

The filters in front of every request:

| Filter | Order | Answers |
| --- | --- | --- |
| `AuthRateLimitFilter` | `HIGHEST_PRECEDENCE + 5` | `429 rate_limited` for the six public auth routes, per client IP: sliding window on the shared store (ADR-023/037). |
| `JwtAuthenticationFilter` | next | `401` for anything not in `PublicEndpoints`; rejects non-canonical paths with `400 malformed_request`. |
| `ApiRateLimitFilter` | `HIGHEST_PRECEDENCE + 15` | `429 rate_limited` per authenticated user (token bucket, Redis-shared, ADR-036) - before any transaction or idempotency key. |

Because the allowlist is **exact** (method + canonical path), a new controller is
protected by default the moment it is written. `DenyByDefaultIntegrationTest`
pins the list, including a real-Tomcat bypass test.

### Tenancy

The tenant is **the organization of the addressed resource**. It is never a
header, never a claim, never a query parameter.

```mermaid
flowchart LR
    issue["issue id"] --> project["project"]
    project --> org["organization"]
    org --> member{"is the caller a member?"}
    member -->|no| nf["404 (same body as missing)"]
    member -->|yes| perm{"role allows it?"}
    perm -->|no| fb["403 forbidden"]
    perm -->|yes| enter["TenantContext.enter(orgId)"]
    enter --> work["use case runs<br/>tenant_id in every log line"]
```

Properties worth memorising:

- `OrganizationAccessService` is the **only** writer of `TenantContext`.
- Entering a *second, different* tenant in one request throws
  `IllegalStateException` — a cross-tenant path fails loudly instead of leaking.
- A denied read for a resource you cannot see is `404`, with the same exception
  class and body as a nonexistent id. `403` is reserved for "you can see it, your
  role may not do it".
- `shared.TenantIsolationIntegrationTest` asserts byte-identical responses
  (status, headers, body minus timestamp), an untouched database, and wrong-input
  variants (e.g. a stale version), because error paths can run before the tenant
  check.

---

## Authentication and sessions

### Login, with throttling

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant T as ThrottledLogin<br/>(NOT transactional)
    participant Th as LoginThrottle<br/>(own transaction)
    participant L as LoginService<br/>(@Transactional)
    participant DB as PostgreSQL

    C->>T: POST /auth/login {email, password}
    T->>Th: acquire(email)
    Note over Th: INSERT ... ON CONFLICT DO UPDATE RETURNING<br/>one atomic statement, before any BCrypt
    Th->>DB: count this attempt in its own transaction
    alt over 5 attempts / 15 min
        Th-->>T: retryAfter
        T-->>C: 429 too_many_attempts + Retry-After<br/>(zero BCrypt, known and unknown e-mails alike)
    else allowed
        T->>L: handle(command)
        L->>DB: load user by normalized e-mail
        L->>L: exactly ONE BCrypt comparison<br/>(dummy hash when there is no user)
        alt wrong password / unknown / inactive
            L-->>C: 401 invalid_credentials
            Note over DB: the count survives this rollback
        else success
            L->>DB: lock user row · new refresh-token family · clear count
            L-->>C: access JWT (15 min) + refresh token
        end
    end
```

Why the odd shape: the counter must survive the login transaction's rollback, so
it commits **before** the login transaction opens. A first version used
`REQUIRES_NEW` from inside that transaction — every request held two pool
connections and a 20-request burst deadlocked a 10-connection pool. `acquire()`
is now `Propagation.NEVER`, so nest it again and it fails immediately (ADR-023).

Per-IP limits, in memory per instance:

| Route | Limit |
| --- | --- |
| `POST /auth/login` | 30 / min |
| `POST /auth/register` | 10 / hour |
| `POST /auth/password/forgot` | 5 / 15 min |
| `POST /auth/password/reset`, `POST /auth/verify-email` | 20 / 15 min |
| `POST /auth/refresh` | 60 / min |
| `POST /auth/logout` | not limited (it only revokes) |

Mail cooldown: at most one forgot/resend mail per user per purpose per 60 s, and
the answer stays `202`.

### Refresh tokens

```mermaid
stateDiagram-v2
    [*] --> Live: login creates a family
    Live --> Rotated: refresh (successor issued)
    Rotated --> Revoked: reuse detected → whole family dies
    Live --> Revoked: logout / password change / reset / deactivation
    Live --> Expired: 14 days sliding, 30 days family cap
    Revoked --> [*]
    Expired --> [*]
```

- Opaque 256-bit secrets; only the SHA-256 is stored.
- Rotation on every use. Presenting an already-rotated token revokes the family
  (theft signal) and records `REFRESH_TOKEN_REUSE_DETECTED`.
- Concurrent refreshes: exactly one wins; the family is revoked.
- Credential changes revoke **all** sessions. Already-issued access tokens stay
  valid until they expire (≤ 15 minutes) — a known, documented trade-off.

### External OIDC

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant IdP as Keycloak
    participant V as DelegatingTokenValidator
    participant O as OidcTokenValidator
    participant P as ExternalIdentityProvisioning
    participant DB as PostgreSQL

    C->>IdP: authorization code + PKCE S256
    IdP-->>C: access token (RS256 / ES256)
    C->>V: Authorization: Bearer <external token>
    V->>V: read alg header, route by algorithm
    V->>O: RS256/ES256 branch only
    O->>IdP: JWKS (cached, refetch cooldown)
    O->>O: verify signature, iss, aud, exp, sub
    O->>DB: lookup by (issuer, subject)
    alt known person
        O-->>C: request proceeds as that user
    else first sign-in
        P->>P: require verified e-mail; refuse if a local account owns it
        P->>DB: create user + external identity link
        P-->>C: request proceeds (audited as EXTERNAL_ACCOUNT_PROVISIONED)
    end
```

An external identity is **never** auto-linked to an existing local account by
e-mail (takeover). Algorithms are pinned per branch, so an RS256 token can never
reach the HMAC validator.

---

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

Plus three tables outside the domain ERD:

| Table | Purpose |
| --- | --- |
| `audit_events` | Append-only trail (`V16` adds triggers refusing UPDATE/DELETE/TRUNCATE). `tenant_id` is NULL for platform events. |
| `outbox_events` | Integration events written with the business change; claimed and delivered by the relay. |
| `login_throttles` | Per-e-mail attempt counters, shared by every instance. |

### Invariants

| Invariant | How it is guaranteed |
| --- | --- |
| An organization always has ≥ 1 `OWNER` | `SELECT … FOR UPDATE` on the organization row; permissions re-checked under the lock |
| A project key is immutable and unique per organization | `ProjectKey` value object + `uq_*` constraint translated to `409` |
| An issue number is unique per project and never reused | `UPDATE projects … RETURNING next_issue_number` in the insert transaction |
| A trashed issue is invisible to everyone but managers | `deleted_at` filter inside the access check, uniform `404` |
| An archived project is read-only for content | `ProjectAccessService.requireWritable` → `409 project_archived` |
| Nobody is assigned to an issue they cannot see | Outbox-driven `AssigneeReconciliation`, decides from current state |
| Every state-changing action is audited | `BEFORE_COMMIT` recorder + `AuditCoverageArchitectureTest` |

---

## Business rules

### Identity

- **Registration.** E-mail trimmed and lower-cased (`Locale.ROOT`), syntax
  validated. Password policy (ADR-007): NFC-normalised; 8 code points minimum;
  72 **UTF-8 bytes** maximum (BCrypt truncates beyond that); no emoji, no
  invisible/control/format characters, no leading/trailing space.
- **Duplicates.** `409 email_already_in_use` — a deliberate, documented
  enumeration trade-off (ADR-019). The race is handled by translating only the
  specific unique constraint, never by catching exceptions in the service.
- **Login.** Every rejection path performs exactly one BCrypt comparison and
  returns the same `401 invalid_credentials`. Throttled attempts do none (that is
  the point of the throttle) — and they are throttled identically for unknown
  addresses.
- **Account tokens.** E-mail verification: 24 h, single use. Password reset:
  30 min, single use. Random 256 bits, stored only as SHA-256, consumed with a
  conditional `UPDATE`.
- **Mail.** Only through `TransactionalMailer`: after commit, async. A rolled-back
  transaction never sends a link to a token that does not exist.
- **Deactivation.** Needs the current password, is blocked by `409 sole_owner` if
  the user is the only OWNER anywhere (an `AccountDeactivationGuard` implemented
  by the organization context), and revokes all refresh sessions.

### Organizations and RBAC

Roles and permissions are rows (`V2`, `V4`, `V6`, `V16`); the database is the
source of truth and `RbacSeedIntegrationTest` keeps the enum in sync.

| Permission | Code | OWNER | ADMIN | MEMBER |
| --- | --- | :---: | :---: | :---: |
| Read members | `member.read` | ✅ | ✅ | ✅ |
| Create projects | `project.create` | ✅ | ✅ | — |
| Manage MEMBER/ADMIN | `member.manage` | ✅ | ✅ | — |
| Grant/revoke/remove OWNER | `owner.manage` | ✅ | — | — |
| Manage every project (incl. PRIVATE) | `project.manage` | ✅ | ✅ | — |
| Read the audit trail | `audit.read` | ✅ | ✅ | — |

- Creating an organization inserts the creator as `OWNER` in the same transaction.
- Adding an `OWNER`, changing a role to/from `OWNER`, or removing an `OWNER`
  additionally requires `owner.manage`.
- Any member may leave (delete their own id) without a permission check.
- Demoting/removing/leaving the last `OWNER` → `409 last_owner`, decided under the
  organization row lock (ADR-013).
- Leaving deletes that user's project grants **in the same transaction** (`V19`
  binds a grant to the organization membership that authorised it), even with the
  relay paused. Assignments they can no longer see are cleaned up by the outbox.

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

- `ORGANIZATION`: every member of the owning organization sees the project and its
  issues. `PRIVATE`: only project members, plus OWNER/ADMIN. The migration to V6
  set **existing** projects to `ORGANIZATION` so nobody silently lost access.
- The creator is inserted as a project member in the same transaction.
- Changing visibility, adding/removing other members, archive and restore require
  `project.manage`. Any project member may leave.
- Archived projects are read-only for content and hidden from the default listing
  (`?archived=true` lists them); governance still works.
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

- The table lives **only** in `IssueStatusTransitions` (ADR-015). An illegal move
  returns `409 invalid_transition` with `currentStatus` and `allowed`, so a UI can
  offer only legal moves. Staying in the same status is not a transition.
- Creation requires visibility of a non-archived project; initial status
  `BACKLOG`, priority defaults to `MEDIUM`.
- The key is `<PROJECT_KEY>-<number>`; the number comes from one atomic
  `UPDATE … RETURNING` in the insert transaction, so a rollback leaves no gap.
- Lookup by key is scoped to the organization:
  `GET /organizations/{orgId}/issues/ENG-42`.
- Edits are partial (`null` = unchanged, empty description clears it), and every
  mutation is a version-conditioned `UPDATE … WHERE id = ? AND version = ?`.
  A stale `expectedVersion` → `409 version_conflict` + the real `currentVersion`.
- Assignee must be able to see the project, otherwise `400 invalid_assignee`.
  `assigneeId: null` unassigns.

### Comments and labels

**Comments** — anyone who can see the issue reads and writes; only the author
edits (version-checked); the author or a `project.manage` holder deletes. Bodies
are plain text 1–10 000 chars, stored verbatim, never rendered as HTML (clients
escape, ADR-016).

**Labels** — curated per project by managers; names unique per project
case-insensitively; colour `#RRGGBB`. Attach/detach are idempotent set operations
(`ON CONFLICT DO NOTHING`), so concurrent label changes never conflict and a
no-op is not audited. Labels are batch-loaded per page (one query, no N+1).

### Archive and trash

| Action | Who | Effect |
| --- | --- | --- |
| `POST /projects/{id}/archive` | `project.manage` | Content writes → `409 project_archived`; hidden from default listing; governance still works |
| `POST /projects/{id}/restore` | `project.manage` | Writable again |
| `DELETE /issues/{id}?expectedVersion=` | `project.manage` | Soft-delete; invisible to everyone else as a uniform `404` |
| `GET /projects/{id}/issues/trash` | `project.manage` | The trash, keyset-paginated |
| `POST /issues/{id}/restore` | `project.manage` | Back to visibility |

Nothing is hard-deleted through the API; the purge job is deferred (Phase 12).

---

## Event-driven core

Every state-changing action publishes an **integration event**
(`<context>.application.event`). Two `BEFORE_COMMIT` listeners consume it inside
the business transaction, and a relay delivers it to everyone else afterwards.

<p align="center">
  <img src="docs/assets/event-pipeline.svg" alt="One transaction writes the change, the audit row and the outbox row; the relay delivers to in-process consumers and RabbitMQ" width="100%">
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
| --- | --- | --- |
| **No crash window for the record** | audit + outbox written `BEFORE_COMMIT` | If the write fails, the action rolls back |
| **No lost reaction** | outbox row + at-least-once relay | Retries, dead-letter state, no ordering promise |

### Audit trail

- **34 event types** (counted from `AuditEventType`): organization, members and
  roles, projects (visibility, membership, archive), the issue lifecycle,
  comments, labels, plus account security and `USER_REGISTERED`.
- **Metadata is identifiers and enums only.** Never titles, comment bodies, names
  or e-mails — an append-only log cannot honour an erasure request, so it must not
  hold anything one could ask to erase.
- **Append-only by trigger** (`V16`): `UPDATE`, `DELETE` and `TRUNCATE` are
  refused for every role, including the application's. Hash-chaining was
  considered and deferred (it serialises every write per tenant and still does not
  protect against a superuser — shipping the trail to write-once storage is the
  real answer).
- **Tenant**: the event's organization when it carries one, else the request's
  `TenantContext`. Both present and different, or a tenant-scoped event with
  neither, is a bug and fails the action. Platform events
  (`USER_REGISTERED`, `LOGGED_IN`, …) have `tenant_id = NULL` and are visible
  through no organization's API.
- **`AuditCoverageArchitectureTest`** fails the build when any integration event
  has no mapping — adding an action without an audit record is impossible to merge
  silently.

<details>
<summary><b>All 34 audit event types</b></summary>

| Area | Types |
| --- | --- |
| Identity (platform, tenant NULL) | `USER_REGISTERED`, `LOGGED_IN`, `LOGGED_OUT`, `PASSWORD_CHANGED`, `PASSWORD_RESET`, `ACCOUNT_DEACTIVATED`, `EMAIL_VERIFIED`, `REFRESH_TOKEN_REUSE_DETECTED`, `EXTERNAL_ACCOUNT_PROVISIONED` |
| Organization | `ORGANIZATION_CREATED`, `MEMBER_ADDED`, `ROLE_CHANGED`, `MEMBER_REMOVED` |
| Project | `PROJECT_CREATED`, `PROJECT_VISIBILITY_CHANGED`, `PROJECT_MEMBER_ADDED`, `PROJECT_MEMBER_REMOVED`, `PROJECT_ARCHIVED`, `PROJECT_RESTORED` |
| Issue | `ISSUE_CREATED`, `ISSUE_UPDATED`, `ISSUE_ASSIGNED`, `ISSUE_STATUS_CHANGED`, `ISSUE_TRASHED`, `ISSUE_RESTORED`, `ISSUE_UNASSIGNED_ON_ACCESS_LOSS` |
| Collaboration | `COMMENT_ADDED`, `COMMENT_EDITED`, `COMMENT_DELETED`, `LABEL_CREATED`, `LABEL_UPDATED`, `LABEL_DELETED`, `ISSUE_LABEL_ADDED`, `ISSUE_LABEL_REMOVED` |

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
- The type stored is the class's **simple name** (`IntegrationEventTypes` scans the
  classpath and fails startup on a clash), so moving an event to another package
  does not orphan rows in flight.
- Claim is `FOR UPDATE SKIP LOCKED` with a 1-minute lease; two relays can drain 40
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
  operators. Integration tests run with the relay **off** and call
  `drainAll()` for determinism.

### Broker transport (in progress)

The 5.2 transport is built and tested but **not yet wired into the running
application** (no production `EventSubscription` bean yet, ADR-027 not written):

```mermaid
flowchart LR
    relay["OutboxRelay<br/>(inside the delivery transaction)"] -->|"publish + waitForConfirmsOrDie<br/>message-id = eventId"| ex{{"topic exchange<br/>nexus.events"}}
    ex -->|"issue.* / issue.IssueCreated"| q["durable queue"]
    q -->|"consumer ok → ack after commit"| ok[["done"]]
    q -->|"failure → republish with attempt+1, ack"| rq["<queue>.retry"]
    rq -->|"TTL expires → dead-letter back"| q
    q -->|"maxAttempts reached"| dlq["<queue>.dlq"]
    q -->|"poison: unreadable/unknown"| dlq
```

- Routing key `<context>.<EventType>`, so a subscriber can bind by context or by
  event.
- Persistent messages, publisher confirms; tenant and caller travel as headers.
- A broker outage **delays** events, never kills them: the relay gives the attempt
  back and retries in 15 s, and `/actuator/health` does not go DOWN because the
  outbox buffers (Rabbit health indicator disabled on purpose).

---

## API reference

Base URL `http://localhost:8080`. Bodies are JSON.

### Authentication and account

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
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
| --- | --- | --- | --- |
| `POST` | `/organizations` | authenticated | Create; caller becomes OWNER |
| `GET` | `/organizations` | authenticated | Paginated list of your organizations |
| `GET` | `/organizations/{id}` | member | Read one |
| `GET` | `/organizations/{id}/members` | `member.read` | Paginated members |
| `POST` | `/organizations/{id}/members` | `member.manage` (+`owner.manage` for OWNER) | Add by e-mail |
| `PATCH` | `/organizations/{id}/members/{userId}` | `member.manage` (+`owner.manage`) | Change role |
| `DELETE` | `/organizations/{id}/members/{userId}` | `member.manage`, or self | Remove / leave |
| `GET` | `/organizations/{id}/audit-events` | `audit.read` | The trail, newest first |

### Projects

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/projects` | `project.create` | Create (PRIVATE by default) |
| `GET` | `/projects/{id}` | visibility | Read |
| `GET` | `/organizations/{id}/projects` | member | List (`?archived=true` for archived) |
| `PATCH` | `/projects/{id}/visibility` | `project.manage` | `ORGANIZATION` / `PRIVATE` |
| `GET` | `/projects/{id}/members` | visibility | Paginated members |
| `POST` | `/projects/{id}/members` | `project.manage` | Add an org member by e-mail |
| `DELETE` | `/projects/{id}/members/{userId}` | `project.manage`, or self | Remove / leave |
| `POST` | `/projects/{id}/archive` | `project.manage` | Make read-only |
| `POST` | `/projects/{id}/restore` | `project.manage` | Restore |

### Issues

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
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
| --- | --- | --- | --- |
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

### Environments (ADR-038)

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `GET` | `/projects/{id}/environments?includeArchived=` | visibility | List, by name (at most 50: not paginated) |
| `GET` | `/projects/{id}/environments/{envId}` | visibility | Read |
| `POST` | `/projects/{id}/environments` | `project.manage`, not archived | Create (`name` slug, `tier` DEVELOPMENT / STAGING / PRODUCTION) |
| `PATCH` | `/projects/{id}/environments/{envId}` | `project.manage`, `expectedVersion` | Rename / change tier |
| `POST` | `/projects/{id}/environments/{envId}/archive` | `project.manage` | Archive (idempotent) |
| `POST` | `/projects/{id}/environments/{envId}/restore` | `project.manage` | Restore (idempotent) |

### Deployments (ADR-039)

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/projects/{id}/environments/{envId}/deployments` | write; `project.manage` for PRODUCTION | Request (`202`, QUEUED; a worker runs it). Honours `Idempotency-Key` |
| `GET` | `/projects/{id}/environments/{envId}/deployments` | visibility | History, newest first, keyset-paginated |
| `GET` | `/projects/{id}/deployments/{deploymentId}` | visibility | Status + timeline |
| `POST` | `/projects/{id}/deployments/{deploymentId}/cancel` | requester or `project.manage` | Stop tracking an in-flight deployment |

### Teams (ADR-041)

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/organizations/{id}/teams` | `team.manage` | Create (`slug` stable and unique, `name`, `description`) |
| `GET` | `/organizations/{id}/teams` | member | Oldest first, keyset-paginated |
| `GET` | `/organizations/{id}/teams/{teamId}` | member | Read |
| `PATCH` | `/organizations/{id}/teams/{teamId}` | `team.manage`, `expectedVersion` | Rename / describe |
| `POST` | `/organizations/{id}/teams/{teamId}/archive` \| `/restore` | `team.manage` | Idempotent |
| `GET` | `/organizations/{id}/teams/{teamId}/members` | member | Members (at most 200: not paginated) |
| `PUT` | `/organizations/{id}/teams/{teamId}/members/{userId}` | `team.manage` | Add an organization member (201 added, 204 already) |
| `DELETE` | `/organizations/{id}/teams/{teamId}/members/{userId}` | `team.manage` | Remove (idempotent) |

### Automations (ADR-042)

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/projects/{id}/automations` | `project.manage` | `DEPLOYMENT_FINISHED` (statuses, environment) -> open an incident; `INCIDENT_OPENED` (min severity) -> add a note |
| `GET` | `/projects/{id}/automations` | visibility | List (at most 50: not paginated) |
| `POST` | `/projects/{id}/automations/{automationId}/enable` \| `/disable` | `project.manage` | Idempotent (automations are immutable otherwise) |
| `GET` | `/projects/{id}/automations/{automationId}/runs` | visibility | DONE / SKIPPED (with reason), newest first, keyset-paginated |

### Incidents (ADR-040)

| Method | Path | Permission | Purpose |
| --- | --- | --- | --- |
| `POST` | `/projects/{id}/incidents` | write | Open (`INCIDENT-n` per organization; `severity` SEV1-SEV4, default SEV3) |
| `GET` | `/projects/{id}/incidents?unresolvedOnly=` | visibility | Newest first, keyset-paginated |
| `GET` | `/projects/{id}/incidents/{incidentId}` | visibility | Detail + `allowedTransitions` |
| `POST` | `/projects/{id}/incidents/{incidentId}/status` | write, `expectedVersion` | OPEN -> ACKNOWLEDGED -> INVESTIGATING -> MITIGATED -> RESOLVED |
| `POST` | `/projects/{id}/incidents/{incidentId}/notes` | write | Plain-text note on the timeline |
| `GET` | `/projects/{id}/incidents/{incidentId}/timeline` | visibility | Opened, status changes, notes; keyset-paginated |
| `POST` | `/projects/{id}/alert-rules` | `project.manage` | `metric GT/GTE/LT/LTE threshold -> severity`, optional environment |
| `GET` | `/projects/{id}/alert-rules` | visibility | List (at most 100: not paginated) |
| `POST` | `/projects/{id}/alert-rules/{ruleId}/disable` | `project.manage` | Disable (idempotent) |
| `POST` | `/projects/{id}/metric-samples` | write | Push a sample; opens incidents for breached rules (one unresolved per rule) |

### Platform

| Method | Path | Auth | Purpose |
| --- | --- | --- | --- |
| `GET` | `/actuator/health` | public | Overall health |
| `GET` | `/actuator/health/liveness` | public | Liveness probe |
| `GET` | `/actuator/health/readiness` | public | Readiness (includes DB) |

No other actuator endpoint is exposed.

---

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
    l2 --> r2["domain codes: 403, 404, 409, 429"]
    l3 --> r3["DomainValidationException → 400<br/>StateConflict → 409<br/>everything else → 500 internal_error"]
```

| Status | When |
| --- | --- |
| `400` | Validation, malformed JSON, bad parameter, invalid cursor, domain rule |
| `401` | Missing/invalid/expired token, invalid credentials, invalid refresh token |
| `403` | Visible resource, role may not do it (`forbidden`) |
| `404` | Does not exist **or** is not visible — same body by design |
| `405` / `406` / `415` | Method, representation, content type |
| `409` | Duplicate, version conflict, invalid transition, archived project, last/sole owner |
| `429` | `rate_limited` (per IP, per user or per tenant) or `too_many_attempts` (per account), all with `Retry-After` |
| `503` | `database_unavailable` (connection pool exhausted / DB down) |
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
`user_not_found`, `rate_limited`, `too_many_attempts`, `database_unavailable`,
`not_acceptable`, `unsupported_media_type`, `method_not_allowed`, `bad_request`,
`internal_error`.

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
- Composite `(owner, timestamp, id)` indexes; `ListingIntegrationTest` asserts the
  index is used and no Sort appears (EXPLAIN, on realistic volume with fresh
  statistics).
- Supported sorts: `createdAt`, `-createdAt` (default), `updatedAt`, `-updatedAt`.
- Issue filters: repeatable `status`, repeatable `priority`, `assigneeId`.

### Concurrency

| Problem | Solution |
| --- | --- |
| Two editors overwrite each other | `UPDATE … WHERE id = ? AND version = ?`, return `409 version_conflict` + real version |
| Duplicate registration race | `saveAndFlush` + translate **only** the specific `uq_*` violation (SQLState 23505) |
| Two people demote the last OWNER | Organization row lock + permission re-check under the lock |
| Two issues created at once | Atomic counter `UPDATE … RETURNING`, same transaction as the insert |
| Concurrent label attach | `ON CONFLICT DO NOTHING` (idempotent set semantics) |
| Assignee lost access | Outbox event → reconciliation re-asks `canSee`, bulk update bumps `version` |

`architecture.OptimisticLockingArchitectureTest` forbids load-modify-save on
`Issue` and requires every `@Modifying` issue query to check **and** bump
`version`, so this cannot regress.

---

## Security model

| Concern | Control |
| --- | --- |
| Authentication | Custom `JwtAuthenticationFilter`: deny-by-default allowlist, exact method + canonical path, `400` for non-canonical paths |
| Access tokens | HS256 pinned both ways, `iss`/`aud`/`jti`/`iat`/`exp` required, 30 s skew, **no PII** in claims |
| External tokens | RS256/ES256 only, `iss`+`aud` pinned, JWKS with refetch cooldown, algorithm confusion impossible |
| Refresh tokens | 256-bit opaque, SHA-256 at rest, rotation, family revocation on reuse, absolute family cap |
| Login | One BCrypt comparison per path; uniform `401`; dummy hash built through the port at startup |
| Credential attacks | Per-account throttle (5/15 min, Postgres) + per-IP limits (in memory) + mail cooldown; 429 with `Retry-After` |
| Tenant isolation | Tenant from the addressed resource only; one per request; uniform `404`; dedicated tenant-escape tests |
| Authorization | Membership first (`404`), then permission (`403`); re-checked under the organization lock |
| Data at rest in logs | MDC carries `trace_id`, `span_id`, `user_id`, `tenant_id`; never tokens or passwords |
| Secrets | Dev JWT secret refused outside `dev`/`test` (`JwtSecretGuard`); production must set `NEXUS_JWT_SECRET` |
| Dependency risk | OWASP dependency-check gating at CVSS ≥ 7, with expiring, justified suppressions (ADR-004) |
| Known holes | Access tokens are not individually revocable; a deactivated user's token lives ≤ 15 min. Rate limits are per instance until Phase 7 |

The project does **not** use Spring Security's filter chain — only
`spring-security-crypto` for BCrypt. That is a deliberate Sprint 0 decision
(ADR-005/009), revisited when OAuth2 support would come for free.

---

## Data and migrations

Flyway owns the schema; Hibernate runs with `ddl-auto: validate` and never
generates DDL. Migrations are append-only (next: `V20__`). Never edit an applied
migration.

| Version | Adds |
| --- | --- |
| `V1` | Baseline: users, organizations, roles, permissions, members, projects, issues, comments, labels, audit |
| `V2` | Seed `OWNER`, `ADMIN`, `MEMBER` |
| `V3` | Composite keyset indexes; drops redundant single-column indexes |
| `V4` | Seed permissions and the role → permission matrix |
| `V5` | Member listing index |
| `V6` | Project visibility + `project.manage` |
| `V7` | Drop the unused `issue_assignees` (ADR-006) |
| `V8` | Comment `version` + listing index; case-insensitive label names; colour check |
| `V9` | `projects.archived_at`, `issues.deleted_at/deleted_by` |
| `V10` | Issue numbers, per-project counter, backfill, uniqueness |
| `V11` | Account tokens, e-mail-verified and password-changed timestamps |
| `V12` | Refresh-token families |
| `V13` | External identities keyed by `(issuer, subject)` |
| `V14` | Label version |
| `V15` | `login_throttles` + window index |
| `V16` | Audit: nullable tenant, append-only triggers, `audit.read`, `(tenant_id, occurred_at, id)` index |
| `V17` | `outbox_events` + partial pending/published indexes |
| `V18` | Account-token issuance index (cooldown covers used and pending tokens) |
| `V19` | Project grants bound to the organization membership that authorised them |

Operational caveat ([`docs/operations/flyway-upgrade.md`](docs/operations/flyway-upgrade.md)):
a development build used `V16` for the token index; a database that applied it
will fail `validate` with a checksum mismatch. Read that file before deploying.

---

## Configuration

Defaults live in `apps/api/src/main/resources/application.yml`; the `docker`
profile overrides hostnames in `application-docker.yml`.

| Variable | Default | Notes |
| --- | --- | --- |
| `NEXUS_JWT_SECRET` | dev-only value | **Required** outside `dev`/`test`, ≥ 32 bytes |
| `NEXUS_JWT_EXPIRATION_MINUTES` | `15` | Access-token lifetime |
| `NEXUS_OIDC_ISSUER` | empty | Enables external OIDC when set |
| `NEXUS_OIDC_AUDIENCE` | `nexus-api` | Required `aud` on external tokens |
| `NEXUS_OIDC_JWKS_URI` | empty | HTTPS (HTTP allowed only for loopback/compose) |
| `NEXUS_MAIL_HOST` / `PORT` / `FROM` | `localhost` / `1025` / `Nexus <no-reply@nexus.local>` | SMTP relay |
| `NEXUS_APP_BASE_URL` | `http://localhost:3000` | Base URL used in e-mail links |
| `NEXUS_RABBIT_HOST` / `PORT` / `USER` / `PASSWORD` | `localhost` / `5672` / `nexus` / `nexus_local_dev` | Broker |
| `NEXUS_DB_CONNECTION_TIMEOUT_MS` | `3000` | Hikari connection timeout (pool of 10) |
| `NEXUS_OTLP_METRICS_EXPORT` | `false` | No collector in compose yet |
| `NVD_API_KEY` | — | CI secret for the OWASP scan |
| `SPRING_PROFILES_ACTIVE` | none | `dev` allows the dev secret; `docker` refuses it |

Application properties worth knowing:

| Property | Default | Meaning |
| --- | --- | --- |
| `nexus.security.login-throttle.max-attempts` | `5` | Per e-mail, per window |
| `nexus.security.login-throttle.window` | `15m` | Fixed window |
| `nexus.security.rate-limit.enabled` | `true` | Per-IP filter on public auth routes |
| `nexus.outbox.relay.enabled` | `true` | Off in tests for determinism |
| `nexus.outbox.relay.poll-interval` | `500ms` | Relay polling |
| `nexus.outbox.relay.batch-size` | `100` | Events per drain |
| `nexus.outbox.relay.max-attempts` | `10` | Then the row is dead |
| `nexus.outbox.retention` | `7d` | Delivered rows purged (dead rows kept) |
| `nexus.messaging.enabled` | `false` | RabbitMQ transport (5.2, in progress) |

---

## Observability

- **Health**: `health` is the only exposed endpoint; `show-details: when-authorized`;
  liveness/readiness groups enabled; readiness includes the database. The Rabbit
  health indicator is **disabled**: the outbox buffers a broker outage, and a
  DOWN health would pull healthy instances (ADR-006/027).
- **Logs**: pattern carries `[u=user_id t=tenant_id]` and `trace_id`/`span_id` on
  every line. The relay adds `event_id` while consumers run.
- **Metrics**: Micrometer with percentile histograms for HTTP server requests;
  recorded but not exposed (Phase 9 moves the scrape endpoint to a separate
  management port).
- **Tracing**: OpenTelemetry bridge, 100 % sampling locally, export disabled until
  a collector exists — enabling it is one property away.
- **Errors**: ordered advice layers keep stack traces in the logs and stable codes
  in the body.

---

## Testing

```mermaid
flowchart TB
    subgraph later["what a CI run proves"]
        i["integration — Testcontainers PostgreSQL<br/>real Tomcat where relevant, real concurrency"]
        u["unit — Mockito, no Spring<br/>domain rules, value objects, services"]
        a["architecture — ArchUnit<br/>layering, AFTER_COMMIT, optimistic locking, audit coverage"]
        t["tenant escapes · EXPLAIN assertions · timing · outbox delivery"]
    end
    u --> i
    a --> u
    i --> t
```

| Layer | Covers | Command |
| --- | --- | --- |
| Unit | Domain rules, value objects, services with Mockito, cursor codec, exception handlers | `./mvnw -B test -Dgroups='!integration'` |
| Architecture | Layering, listener phases, optimistic-locking discipline, audit coverage | part of the unit job |
| Integration | Real Spring + Tomcat, Testcontainers PostgreSQL, Mailpit, RabbitMQ container, concurrency, tenant escapes, EXPLAIN | `./mvnw -B verify -Dgroups='integration'` |

The suite deliberately contains the tests that a demo would skip:

- **tenant escape**: an attacker who is a member of a *different real*
  organization gets a byte-identical `404`, and the database is untouched — also
  with wrong inputs (stale version), because error paths can run before the tenant
  check;
- **real races**: optimistic locking over HTTP (10 writers, 20 rounds), duplicate
  registration, issue-number allocation, label attach, last-OWNER demotion;
- **login timing**: medians for unknown e-mail vs wrong password must stay
  between 0.5× and 2.0× (measured ~1.0× after ROADMAP 1.4);
- **throttle burst**: 20 parallel logins produce exactly 5 `401` and 15 `429`
  without deadlocking the pool;
- **no audit, no action**: a trigger refuses the audit INSERT and the issue is
  rolled back;
- **outbox**: rolled-back change leaves no row; two relays drain 40 events with
  exactly-once delivery; failing consumer → backoff → dead; poison dead at once;
- **mail after commit**: a rolled-back registration sends nothing.

<details>
<summary><b>Verification log — 2026-11-24</b></summary>

| What was run | Result |
| --- | --- |
| `./mvnw -B clean test -Dgroups='!integration'` on Temurin **25.0.5.1** | **246 tests, 0 failures, 0 errors** |
| `./mvnw -B clean verify -Dgroups='integration'` (Testcontainers) | **184 tests, 0 failures, 0 errors** — then the run aborts inside `MessagingIntegrationTest` (see below) |
| Checkstyle | gating in CI (`config/checkstyle/checkstyle.xml`) |
| OWASP dependency-check | gating at CVSS ≥ 7 in CI |

Always use `./mvnw clean …` when verifying: the IDE writes `.class` files into
`target/` and Maven's incremental build can otherwise skip compilation — a false
"it compiles" (ADR-011).

Note: the working tree at the time of writing contained **uncommitted** 5.2
(RabbitMQ) work, so the numbers above describe that tree, not `develop`.

**The one failure is the in-progress 5.2 test, not the domain.** The populated
Testcontainers RabbitMQ container is closed while a cached Spring context's
`SimpleMessageListenerContainer`s are still restarting against the dead socket
(`Attempting to connect to: [localhost:56575]`, `Socket closed`, every ~5 s); the
forked JVM is eventually terminated (exit `143`) and Surefire reports "the forked
VM terminated without properly saying goodbye". Fix direction: one broker
container per test JVM, and stop the listener containers *before* the container
stops (or bound the retry with a shutdown hook). Everything DOMAIN-side passed.

</details>

---

## Continuous integration

`.github/workflows/ci.yml`, on pushes and PRs to `main`/`develop`, on JDK 25:

```mermaid
flowchart LR
    compile["compile"] --> lint["checkstyle (gating)"]
    compile --> unit["unit tests"]
    compile --> integ["integration tests<br/>Testcontainers"]
    compile --> sec["OWASP dependency-check<br/>CVSS >= 7, NVD cache"]
    lint --> build["package"]
    unit --> build
    integ --> build
    sec --> build
    build --> docker["docker build<br/>(main only)"]
```

- `pr-title.yml` enforces Conventional Commits on the PR title; the repo uses
  squash merges, so the PR title *is* the commit message.
- The OWASP job fails fast with a readable message when `NVD_API_KEY` is missing
  or not yet activated, instead of hanging on a rate-limited download.
- Registry push and deploy are deliberately not wired yet: there is no target
  environment until Phase 12.

---

## Roadmap

Phases 0–4 are complete, 5.1 is complete and 5.2 is in progress. The rest is
listed, in order, in [`docs/ROADMAP.md`](docs/ROADMAP.md).

```mermaid
pie showData
    title Roadmap checkboxes (80 items)
    "done" : 37
    "in progress (5.2)" : 1
    "todo" : 42
```

```mermaid
flowchart LR
    p0["Phase 0<br/>build &amp; run"] --> p1["Phase 1<br/>fix known defects"]
    p1 --> p2["Phase 2<br/>core domain"]
    p2 --> p3["Phase 3<br/>identity hardening"]
    p3 --> p4["Phase 4<br/>audit"]
    p4 --> p5["Phase 5<br/>event-driven"]
    p5 --> p6["Phase 6<br/>realtime + cache"]
    p6 --> p7["Phase 7<br/>distributed limits"]
    p7 --> p8["Phase 8<br/>operations domain"]
    p8 --> p9["Phase 9<br/>observability"]
    p9 --> p10["Phase 10<br/>AI tool-calling"]
    p10 --> p11["Phase 11<br/>web client"]
    p11 --> p12["Phase 12<br/>K8s · Terraform"]
    p12 --> p13["Phase 13<br/>load &amp; chaos"]
    p13 --> p14["Phase 14<br/>continuous docs"]

    classDef done fill:#0f766e,stroke:#14b8a6,color:#ecfeff
    classDef active fill:#7c2d12,stroke:#fb923c,color:#ffedd5
    classDef todo fill:#1e293b,stroke:#475569,color:#cbd5e1
    class p0,p1,p2,p3,p4 done
    class p5 active
    class p6,p7,p8,p9,p10,p11,p12,p13,p14 todo
```

Next five things, in order: **5.2** finish RabbitMQ (ADR-027, a real
`EventSubscription`, a broker outage test) → **5.3** idempotency
(`processed_events`, `Idempotency-Key`) → **5.4** notification context →
**5.5** decide worker topology → **6.1** WebSocket gateway.

---

## Architecture decision records

Every significant decision has a record in [`docs/adr`](docs/adr). The ones worth
reading first:

| ADR | Decision |
| --- | --- |
| [001](docs/adr/ADR-001-modular-monolith.md) | Modular monolith, not microservices |
| [002](docs/adr/ADR-002-optimistic-locking-conditional-update.md) | Optimistic locking via version-conditioned `UPDATE` |
| [005](docs/adr/ADR-005-deny-by-default-authentication.md) | Deny-by-default authentication via an allowlist |
| [006](docs/adr/ADR-006-no-dependency-without-a-code-path.md) | No dependency without a code path (Redis, tables, columns) |
| [007](docs/adr/ADR-007-password-policy.md) | Password policy: NFC, 72 bytes, no emoji/invisible chars |
| [008](docs/adr/ADR-008-domain-event-listeners-after-commit.md) | Domain-event listeners run after commit |
| [009](docs/adr/ADR-009-jwt-hygiene.md) | JWT hygiene: HS256 pinned, no PII, guarded dev secret |
| [010](docs/adr/ADR-010-validation-error-contract.md) | Stable error codes, English text, deterministic field errors |
| [011](docs/adr/ADR-011-spring-boot-4-2.md) | Spring Boot 4.2 / Framework 7 / Hibernate 7 / Jackson 3 |
| [012](docs/adr/ADR-012-keyset-pagination.md) | Keyset pagination, composite indexes, opaque cursor |
| [013](docs/adr/ADR-013-organization-rbac.md) | RBAC: explicit guard, DB-seeded matrix, row lock for last OWNER |
| [014](docs/adr/ADR-014-project-visibility.md) | Per-project `ORGANIZATION`/`PRIVATE` visibility |
| [015](docs/adr/ADR-015-issue-workflow-and-editing.md) | Fixed workflow, single assignee, versioned edits |
| [016](docs/adr/ADR-016-comments-and-labels.md) | Comments and labels, plain text, idempotent set membership |
| [017](docs/adr/ADR-017-archive-and-trash.md) | Archive projects, trash issues; nothing irreversible |
| [018](docs/adr/ADR-018-issue-keys.md) | Per-project issue counter in the insert transaction |
| [019](docs/adr/ADR-019-account-tokens-and-mail.md) | Single-use hashed tokens, mail after commit |
| [020](docs/adr/ADR-020-refresh-tokens.md) | Opaque rotating refresh tokens with family revocation |
| [021](docs/adr/ADR-021-oidc-resource-server.md) | External OIDC Resource Server, JIT provisioning, no e-mail linking |
| [022](docs/adr/ADR-022-tenant-context.md) | Tenant context from the addressed resource, one per request |
| [023](docs/adr/ADR-023-auth-rate-limits.md) | Per-account throttle, per-IP limits, mail cooldown — and why not `REQUIRES_NEW` |
| [024](docs/adr/ADR-024-audit-trail.md) | Audit written in the business transaction, append-only, per-tenant read |
| [025](docs/adr/ADR-025-transactional-outbox.md) | Transactional outbox with a polling relay |
| [026](docs/adr/ADR-026-java-25.md) | Java 25 everywhere at once |

---

## Known gaps and review notes

Honest list, in the spirit of the project's own rules. None of this is hidden
behaviour — it is work not done yet or documentation that lags the code.

```mermaid
quadrantChart
    title Known gaps: impact vs effort
    x-axis low effort --> high effort
    y-axis low impact --> high impact
    quadrant-1 plan properly
    quadrant-2 do next
    quadrant-3 tidy up
    quadrant-4 postpone
    Broker not wired 5.2: [0.45, 0.85]
    Idempotency 5.3: [0.55, 0.8]
    Notifications 5.4: [0.65, 0.6]
    Access tokens not revocable: [0.7, 0.55]
    Rate limits per instance: [0.5, 0.45]
    No OpenAPI spec: [0.35, 0.5]
    Stale system-context doc: [0.1, 0.35]
    No dead-row alert: [0.15, 0.3]
    No load or chaos numbers: [0.85, 0.4]
```

**Functional gaps**

- **5.2 is not wired**: the RabbitMQ transport, topology and listener exist and
  are tested, but no production `EventSubscription` bean is declared, ADR-027 is
  not written, and the work is uncommitted. In-process consumers are the only
  destination today. Its integration test currently **hangs at teardown** (the
  broker container closes while listener containers keep retrying), which is why
  the full `verify` run is not green even though every domain test passes.
- **No idempotency (5.3)**: the outbox promises at-least-once and the broker
  message carries `message-id = eventId`, but there is no `processed_events`
  table and no `Idempotency-Key` for HTTP mutations. Consumers must be idempotent
  by construction — today `AssigneeReconciliation` is, by deciding from current
  state.
- **No notification context** (5.4), no WebSocket (6.1), no cache (6.3), no
  deployments/incidents/teams (Phase 8), no observability stack (Phase 9), no AI
  (Phase 10), no web client (Phase 11), no Kubernetes/Terraform (Phase 12), no
  load or chaos numbers (Phase 13).
- **Access tokens are not individually revocable.** Deactivation and password
  changes revoke refresh sessions; an already-issued access token remains valid
  for up to 15 minutes (except on endpoints that reload the user).
- **Rate limits are per instance** (`AuthRateLimitFilter`). With N instances the
  effective per-IP limit is N × the configured one. The per-account throttle is
  shared in Postgres and is exact.
- **Registration still reveals an existing e-mail** through
  `409 email_already_in_use`, an accepted trade-off documented in ADR-019,
  mitigated by the per-IP limit.
- **`login_throttles` grows** with distinct submitted e-mails; the cleanup job is
  Phase 7.
- **Dead outbox rows need a human.** `backlog()` exposes counts; there are no
  metrics or alerts on them yet (Phase 9).
- **No OpenAPI/springdoc spec** is committed (ROADMAP 12.1), so the API reference
  above is maintained by hand and by tests, not generated.
- **No purge** for trashed issues or archived projects (Phase 12).

**Documentation that lags the code**

- [`docs/architecture/system-context.md`](docs/architecture/system-context.md)
  still describes Sprint 0: it says permissions and project membership are not
  enforced and that RabbitMQ is absent. Both are wrong now (ADR-013/014/022/025).
- Some Javadocs understate later phases (e.g. `LoginService` still says rate
  limiting is out of scope, `IssueStatus` historically said "no transition rules
  yet"). The behaviour is correct; the prose is stale.
- ADR-024 says "30 event types"; the enum now has **34** (labels, comment edits
  and account security were added in 4.5).

**Small code observations**

- `Email`, `Slug` and `ProjectKey` call `toLowerCase()`/`toUpperCase()` **without
  `Locale.ROOT`**, although the project rule requires it. It passes on a `pt_BR`
  machine and breaks under a Turkish default locale.
- `ProjectAccessService.requireWritable` loads the project and then calls
  `requireActive`, which loads it again; it could check `isArchived()` directly
  and save one query.
- `CommentService.delete` intentionally has no version check: moderation should
  not fail because someone edited concurrently. A decision, not an oversight —
  but worth stating in the ADR.

---

## Contributing

- Branches: `feature/*` and `fix/*` off `develop`; `develop` → `main` only via a
  reviewed PR with green CI. See [`CONTRIBUTING.md`](CONTRIBUTING.md).
- Commits: Conventional Commits; the PR title becomes the commit message.
- Every change is measured against
  [`docs/architecture/definition-of-done.md`](docs/architecture/definition-of-done.md):
  code, unit + integration tests, API docs, logging, metrics, tracing, security,
  error handling, migration, ADR/docs, CI, performance.
- Security reports: [`SECURITY.md`](SECURITY.md).
- License: [MIT](LICENSE).
