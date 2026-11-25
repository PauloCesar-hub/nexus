<p align="center">
  <img src="docs/assets/nexus-banner.svg" alt="NEXUS — Distributed Engineering and Operations Platform: eleven bounded contexts plus a shared kernel in one modular monolith" width="100%">
</p>

<p align="center">
  <a href="https://github.com/PauloCesar-hub/nexus/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/badge/CI-compile%20%C2%B7%20lint%20%C2%B7%20unit%20%C2%B7%20integration%20%C2%B7%20owasp-0f172a?style=flat-square"></a>
  <img alt="Java" src="https://img.shields.io/badge/Java-25-0f172a?style=flat-square&logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-4.2-0f172a?style=flat-square&logo=springboot&logoColor=white">
  <img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-16-0f172a?style=flat-square&logo=postgresql&logoColor=white">
  <img alt="RabbitMQ" src="https://img.shields.io/badge/RabbitMQ-4.1-0f172a?style=flat-square&logo=rabbitmq&logoColor=white">
  <img alt="Redis" src="https://img.shields.io/badge/Redis-7-0f172a?style=flat-square&logo=redis&logoColor=white">
  <img alt="License" src="https://img.shields.io/badge/license-proprietary-0f172a?style=flat-square">
</p>

# NEXUS

NEXUS is a **multi-tenant engineering and operations platform**, built as a
**modular monolith** (ADR-001): one deployable, one schema, eleven bounded
contexts separated by package boundaries and application-service contracts,
not by network hops.

A team can register, create an **organization**, open **projects**, track
**issues** with human keys (`ENG-42`), discuss them in **comments**, tag them
with **labels**, define **environments**, request **deployments**, push
**metric samples** that open **incidents** through **alert rules**, group people
into **teams**, and let **automations** react to what happened. Every
state-changing action lands in an append-only **audit trail**, every reaction
survives crashes through a **transactional outbox**, and every request is
traceable through logs and spans that carry the same ids.

This README describes **what the code actually does** at roadmap **9.1**, plus
the 9.2 trace-continuity work that is already in the tree. The last section is
an honest list of what it does not do yet — including the few places where
documentation and code disagree.

<br>

| | |
|---|---|
| **Stack** | Java 25 · Spring Boot 4.2 (Framework 7, Hibernate 7, Jackson 3, Tomcat 11) · PostgreSQL 16 · Flyway · RabbitMQ 4.1 · Redis 7 · STOMP |
| **Shape** | Modular monolith, **11 bounded contexts + shared kernel**, 631 Java files, 44 ADRs, 27 migrations |
| **Delivery** | Docker Compose locally; one image with two runtime roles (`api`, `worker`); GitHub Actions (compile, Checkstyle, unit, integration, OWASP) |
| **Verification** | **394** unit/architecture tests and **448** integration tests green on Temurin **25.0.5.1** (2026-11-25) — see [Testing](#testing) |
| **Status** | Roadmap phases 0–8 complete, 9.1 complete, 9.2 in progress; 54 of 81 checkboxes done |

---

## Table of contents

- [What it does today](#what-it-does-today)
- [Quick start](#quick-start)
- [A ten-minute tour](#a-ten-minute-tour)
- [Architecture](#architecture)
  - [System context](#system-context)
  - [Runtime topology](#runtime-topology)
  - [The eleven contexts](#the-eleven-contexts)
  - [Layering rules](#layering-rules)
  - [Life of a request](#life-of-a-request)
  - [Tenancy](#tenancy)
  - [Operational write locks](#operational-write-locks)
- [Authentication and sessions](#authentication-and-sessions)
  - [Login and throttling](#login-and-throttling)
  - [Refresh tokens](#refresh-tokens)
  - [External OIDC](#external-oidc)
- [Domain model](#domain-model)
- [Business rules](#business-rules)
  - [Identity](#identity)
  - [Organizations and RBAC](#organizations-and-rbac)
  - [Projects and visibility](#projects-and-visibility)
  - [Issues, keys and workflow](#issues-keys-and-workflow)
  - [Comments and labels](#comments-and-labels)
  - [Environments](#environments)
  - [Deployments](#deployments)
  - [Incidents and alert rules](#incidents-and-alert-rules)
  - [Teams](#teams)
  - [Automations](#automations)
  - [Archive and trash](#archive-and-trash)
- [Event-driven core](#event-driven-core)
  - [The write path](#the-write-path)
  - [Audit trail](#audit-trail)
  - [Transactional outbox](#transactional-outbox)
  - [Broker transport](#broker-transport)
  - [Exactly-once effects](#exactly-once-effects)
  - [Notifications](#notifications)
  - [Realtime](#realtime)
- [Caching and rate limiting](#caching-and-rate-limiting)
  - [Cache-aside](#cache-aside)
  - [Rate limits](#rate-limits)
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

No web client (Phase 11), no AI tool-calling (Phase 10), no Kubernetes or
Terraform (Phase 12), no load/chaos numbers (Phase 13), no observability stack
in compose (Phase 9.2–9.5), no OpenAPI document (12.1). Deployments run a
**simulated executor**; see [Deployments](#deployments).

---

## Quick start

Prerequisites: Docker (Compose v2), JDK 25, and `bash`. The Maven wrapper is
not committed — generate its jar once.

```bash
git clone https://github.com/PauloCesar-hub/nexus.git
cd nexus

bash scripts/bootstrap.sh      # one-time: creates maven-wrapper.jar
docker compose up -d           # postgres · redis · mailpit · keycloak · rabbitmq
```

Infrastructure only, API from source (hot reload, `dev` profile):

```bash
cd apps/api
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Or the whole stack as containers (same image, two roles):

```bash
export NEXUS_JWT_SECRET=$(openssl rand -base64 48)   # required outside dev/test
docker compose --profile app up -d --build
curl -s localhost:8080/actuator/health
```

| Service | URL | Credentials |
|---|---|---|
| API | `http://localhost:8080` | Bearer JWT |
| PostgreSQL | `localhost:5432` | `nexus` / `nexus_local_dev` |
| Redis | `localhost:6379` | — |
| Mailpit (read e-mails) | `http://localhost:8025` | — |
| Keycloak (optional IdP) | `http://localhost:8180` | `admin` / `admin`; user `dev@nexus.local` / `dev-password-123` |
| RabbitMQ management | `http://localhost:15672` | `nexus` / `nexus_local_dev` |

> **Ports are bound to `127.0.0.1`.** Nothing in compose is meant to be reachable
> from another machine. The credentials above are development-only.

Smoke test in one block:

```bash
API=http://localhost:8080

curl -s -X POST $API/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"correct horse battery staple","displayName":"Dev"}'

TOKEN=$(curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"correct horse battery staple"}' | jq -r .accessToken)

ORG=$(curl -s -X POST $API/organizations -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Acme","slug":"acme"}' | jq -r .id)

curl -s -X POST $API/projects -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"organizationId\":\"$ORG\",\"name\":\"Platform\",\"key\":\"ENG\"}"

curl -s -X POST $API/issues -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"projectId":"<project-id>","title":"First issue"}'
```

E-mail verification is not required to log in; it is required for the account
to be considered verified. Read the message in Mailpit and call
`POST /auth/verify-email` with its token.

---

## A ten-minute tour

The tour uses only `curl` and `jq`. Replace ids where marked `<…>`.

**1 · Register, verify, log in.** Registration returns `201` with
`{id, email, displayName}`. Login returns an access token (15 min) and a refresh
token (30 days, rotating).

```bash
curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"dev@example.com","password":"correct horse battery staple"}'
```

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "tokenType": "Bearer",
  "expiresInSeconds": 900,
  "refreshToken": "0f9c…",
  "refreshExpiresInSeconds": 2592000
}
```

**2 · Create an organization.** The caller becomes `OWNER` in the same
transaction.

```bash
curl -s -X POST $API/organizations -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Acme","slug":"acme"}'
```

**3 · Create a project.** `PRIVATE` is the default; `key` is immutable and
unique per organization.

```bash
curl -s -X POST $API/projects -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d "{\"organizationId\":\"$ORG\",\"name\":\"Platform\",\"key\":\"ENG\",\"visibility\":\"ORGANIZATION\"}"
```

**4 · Create an issue and read it by key.** The number comes from an atomic
`UPDATE … RETURNING`; the display key is derived.

```bash
curl -s -X POST $API/issues -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"projectId":"<project-id>","title":"Deploy pipeline","priority":"HIGH"}'

curl -s "$API/organizations/$ORG/issues/ENG-1" -H "Authorization: Bearer $TOKEN"
```

**5 · Move it through the workflow.** `expectedVersion` is mandatory. A stale
version returns `409 version_conflict` with the real `currentVersion`; an illegal
move returns `409 invalid_transition` with `allowed`.

```bash
curl -s -X PATCH $API/issues/<issue-id>/status -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"status":"IN_PROGRESS","expectedVersion":0}'
```

**6 · Comment and label.** Comments are plain text, 1–10 000 characters.
Labels are per project; attaching twice is a no-op.

```bash
curl -s -X POST $API/issues/<issue-id>/comments -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"body":"Reproduced on staging."}'

curl -s -X POST $API/projects/<project-id>/labels -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"backend","color":"#38bdf8"}'

curl -s -X POST $API/issues/<issue-id>/labels/<label-id> -H "Authorization: Bearer $TOKEN"
```

**7 · Define an environment and request a deployment.** A request returns
`202` with a `QUEUED` deployment; a worker runs one step per delivered event.
`release` is free text, and build metadata can force a failure (see
[Deployments](#deployments)).

```bash
curl -s -X POST $API/projects/<project-id>/environments -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"staging","tier":"STAGING"}'

curl -s -X POST $API/projects/<project-id>/environments/<env-id>/deployments \
  -H "Authorization: Bearer $TOKEN" -H 'Idempotency-Key: 3f1c9a7e' \
  -H 'Content-Type: application/json' -d '{"release":"1.4.2"}'

curl -s $API/projects/<project-id>/deployments/<deployment-id> -H "Authorization: Bearer $TOKEN"
```

**8 · Push a metric sample, get an incident.** A rule `error_rate GT 5 →
SEV2` opens at most one unresolved incident; the rule row is locked while
deciding, so two concurrent samples cannot burn two `INCIDENT-n` numbers.

```bash
curl -s -X POST $API/projects/<project-id>/alert-rules -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"metric":"error_rate","comparator":"GT","threshold":5,"severity":"SEV2"}'

curl -s -X POST $API/projects/<project-id>/metric-samples -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"metric":"error_rate","value":9.5}'
```

**9 · Automate a reaction.** `DEPLOYMENT_FINISHED` (any failure status) can open
an incident; `INCIDENT_OPENED` can add a note. The consumer claims
`(automation, event)` before acting, so a redelivery does nothing.

```bash
curl -s -X POST $API/projects/<project-id>/automations -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"Failed deploy -> incident","trigger":"DEPLOYMENT_FINISHED","statuses":["FAILED","ROLLBACK_FAILED"],"severity":"SEV2"}'
```

**10 · Read what happened.** The audit trail needs `audit.read` (OWNER/ADMIN);
notifications are personal; realtime is a STOMP connection with the token in
`CONNECT` only.

```bash
curl -s "$API/organizations/$ORG/audit-events?limit=20" -H "Authorization: Bearer $TOKEN"
curl -s "$API/me/notifications?unread=true" -H "Authorization: Bearer $TOKEN"
```

---

## Architecture

### System context

```mermaid
flowchart LR
    engineer["Engineer / team member<br/>REST + STOMP client"]
    admin["Organization owner / admin"]
    operator["Operator<br/>health probes · logs · spans"]

    subgraph nexus["NEXUS — one deployable, one schema"]
        direction TB
        api["api role<br/>HTTP · STOMP"]
        worker["worker role<br/>outbox relay · consumers"]
    end

    pg[("PostgreSQL 16<br/>source of truth")]
    redis[("Redis 7<br/>limits · cache bus · fan-out")]
    rabbit[["RabbitMQ 4.1<br/>optional transport"]]
    smtp["SMTP / Mailpit<br/>account mail"]
    idp["External OIDC provider<br/>Keycloak in compose"]
    otel["OTLP collector<br/>Phase 9.2"]

    engineer --> api
    admin --> api
    api --> pg
    worker --> pg
    api --> redis
    worker --> redis
    worker --> rabbit
    api -.->|JWKS| idp
    worker -->|after commit| smtp
    api -.->|spans, metrics| otel
    operator -.-> api
```

### Runtime topology

<p align="center">
  <img src="docs/assets/runtime-topology.svg" alt="One image runs as an API instance and a worker instance, backed by PostgreSQL, Redis, RabbitMQ, Mailpit and an optional OIDC provider" width="100%">
</p>

One artifact, two roles (ADR-030). `nexus.runtime.roles` defaults to `api,worker`;
a worker-only instance serves health probes only.

```mermaid
flowchart TB
    subgraph image["nexus-api jar"]
        direction LR
        subgraph a["roles include api"]
            a1["JWT filter · controllers"]
            a2["STOMP gateway /ws"]
        end
        subgraph w["roles include worker"]
            w1["OutboxRelay<br/>poll 500 ms · batch 100"]
            w2["IntegrationEventConsumers<br/>local or broker"]
        end
    end

    a1 --> db[(PostgreSQL)]
    a2 --> db
    w1 --> db
    w2 --> db
    w1 -.->|fan-out| r[(Redis)]
    w2 -.->|publish| m[[RabbitMQ]]
    w1 -->|deliver locally| w2
```

Why this matters: the relay and the consumers can live in a different process
from the HTTP request that wrote the event, and the same jar runs in both.
Scale `worker` independently (`docker compose --profile app up -d --scale worker=2`)
— claiming uses `FOR UPDATE SKIP LOCKED`, so replicas compete safely.

### The eleven contexts

`architecture.LayeringArchitectureTest` lists every context; a new package at
`com.nexus.api.<name>` fails the build until it is added there.

| Context | Owns | Calls (application services only) |
|---|---|---|
| `identity` | users, credentials, JWT, refresh families, account tokens, external identities | — |
| `organization` | organizations, memberships, roles, permissions | identity (account lookup) |
| `project` | projects, visibility, project members | organization |
| `issue` | issues, statuses, comments, labels | project |
| `deployment` | environments, deployments, transitions | project |
| `incident` | alert rules, incidents, timeline, counters | project, deployment (environment) |
| `team` | teams and members | organization |
| `automation` | automations and runs | project, incident |
| `notification` | per-user notifications | issue, project, organization |
| `realtime` | STOMP sessions, destinations, fan-out | issue |
| `audit` | append-only trail, filtered listing | — (fed by events) |
| `shared` | kernel: security, outbox, idempotency, cache, rate limits, pagination, errors, mail | — |

```mermaid
flowchart LR
    identity
    organization --> identity
    project --> organization
    issue --> project
    deployment --> project
    incident --> project
    incident --> deployment
    team --> organization
    automation --> project
    automation --> incident
    notification --> issue
    notification --> project
    notification --> organization
    realtime --> issue
    audit -.->|consumes events| organization
    audit -.->|consumes events| project
    audit -.->|consumes events| issue
    audit -.->|consumes events| deployment
    audit -.->|consumes events| incident
    shared -.-> identity
    shared -.-> organization
    shared -.-> project
    shared -.-> issue
```

Rules that the compiler and ArchUnit enforce:

- Cross-context calls hit the other context's **application** services, never
  its repositories or entities; other aggregates are referenced by `UUID`.
- Project-scoped contexts receive a `ProjectRef` from the access check
  (`refForMember` / `refForWrite` / `visibleRef`) and never re-read the project
  for its key.
- Integration events carry **ids, primitives and enum names only** — never a
  domain type from the producing context.

### Layering rules

```mermaid
flowchart TB
    rest["interfaces/rest<br/>controllers · request/response records"]
    ws["interfaces/websocket<br/>STOMP inbound / outbound"]
    app["application<br/>command · query · service · event"]
    dom["domain<br/>model · valueobject · repository · event"]
    infra["infrastructure<br/>persistence · security · messaging · simulation"]

    rest --> app
    ws --> app
    app --> dom
    infra --> dom
    infra --> app
    app -. "never imports" .-> infra
```

- Domain repositories are interfaces; Spring Data lives in
  `infrastructure/persistence` behind an `*Adapter`. `application` never imports
  Spring Data.
- The only exception is `infrastructure/messaging`, which may use Spring Data
  Redis as a pub/sub transport (ADR-032/033) — never JPA.
- Entities carry the minimal JPA annotations directly; value objects (`Email`,
  `Slug`, `ProjectKey`) use `@Converter(autoApply = true)`.
- One public type per file.

ArchUnit suites in `architecture/`:

| Test | Fails when |
|---|---|
| `LayeringArchitectureTest` | a layer imports something it must not, or a context is missing from the list |
| `OptimisticLockingArchitectureTest` | an issue mutation is load-modify-save instead of a version-conditioned update |
| `EventListenerArchitectureTest` | a domain-event listener is not `@TransactionalEventListener` (AFTER_COMMIT) |
| `AuditCoverageArchitectureTest` | an integration event has no audit mapping |
| `AutomationAcyclicityTest` | an action's `causes()` graph contains a cycle |

### Life of a request

<p align="center">
  <img src="docs/assets/request-pipeline.svg" alt="Filter order: per-IP auth limits, JWT authentication, per-user token bucket, idempotency key, then controller, application service, adapter and PostgreSQL" width="100%">
</p>

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant AR as AuthRateLimitFilter<br/>+5
    participant J as JwtAuthenticationFilter<br/>+10
    participant UR as ApiRateLimitFilter<br/>+15
    participant I as IdempotencyKeyFilter<br/>+20
    participant CT as Controller
    participant S as Application service
    participant DB as PostgreSQL

    C->>AR: POST /projects
    AR->>AR: per-IP sliding window on /auth/* only
    AR->>J: pass
    J->>J: canonical path? Bearer token? allowlist?
    J->>J: principal + user_id in MDC and span
    J->>UR: pass
    UR->>UR: token bucket for this user
    UR->>I: pass (429 never opens a transaction)
    I->>DB: reserve (user, Idempotency-Key)
    I->>CT: one transaction opened here
    CT->>S: command
    S->>DB: access check → tenant entered
    S->>DB: change + audit + outbox (same tx)
    S-->>I: response
    I->>DB: store status, content type and body, then commit
    I-->>C: response (or replay later)
```

Filter order is deliberate. The per-user limit runs **before** idempotency, so a
refused request never reserves a key. Anonymous requests only reach the auth
filters, which key on the client address (`getRemoteAddr()`), never on a header.

```mermaid
flowchart TD
    start(["controller method"]) --> require["CurrentPrincipalHolder.require()<br/>defence in depth"]
    require --> access{"access service"}
    access -->|"not visible / not a member"| nf["404 — same body as nonexistent"]
    access -->|"visible, role may not"| fb["403 forbidden"]
    access -->|"granted"| tenant["TenantContext.enter(orgId)<br/>once per request"]
    tenant --> tx["@Transactional service<br/>joins the request transaction"]
    tx --> repo["repository adapter"]
    repo --> pg[(PostgreSQL)]
    tx --> events["publish integration event"]
    events --> audit["AuditRecorder BEFORE_COMMIT"]
    events --> outbox["OutboxWriter BEFORE_COMMIT"]
    audit --> pg
    outbox --> pg
```

### Tenancy

Tenant identity is **never** taken from a header or a claim (ADR-022). It is the
organization of the addressed resource, entered by `OrganizationAccessService`
only after access is granted, and one per request.

```mermaid
flowchart LR
    req["request<br/>/organizations/{orgId}/teams/{teamId}"] --> org{"membership of orgId?"}
    org -->|no| nf1["404 organization_not_found"]
    org -->|yes| child{"child belongs to orgId?"}
    child -->|no| nf2["404 team_not_found"]
    child -->|yes| perm{"permission?"}
    perm -->|no| fb["403 forbidden"]
    perm -->|yes| tenant["TenantContext = orgId"]
    tenant --> work["work + audit + outbox"]
```

The child filter matters: with **another tenant's** id in the path, the access
check fails first and the child filter is never exercised. The suite therefore
also tries the other tenant's child id under the caller's **own** scope
(`/organizations/{mine}/teams/{theirs}`) — that is how ADR-041 found a missing
check.

`RequestContextTags` writes `user_id`, `tenant_id` and `event_id` to the MDC and
to the current span together (ADR-044), so logs and traces cannot disagree.
Ids only — never an e-mail or a name.

### Operational write locks

Operations that touch an environment, deployment, alert rule, automation or
incident go through `ProjectAccessService.lockForOperationalWrite` (or
`…ForManaged…` when `project.manage` is required), ADR-043:

```mermaid
sequenceDiagram
    autonumber
    participant S as Application service
    participant P as ProjectAccessService
    participant DB as PostgreSQL

    S->>P: lockForOperationalWrite(projectId, caller)
    P->>DB: SELECT project FOR UPDATE
    P->>DB: membership FOR SHARE
    P->>DB: re-check visibility under the locks
    alt archived or not visible
        P-->>S: false / 409 project_archived / 404
    else granted
        P-->>S: ProjectRef
        S->>DB: insert/update child row
    end
    Note over P,DB: a removal or demotion cannot land<br/>between the check and the commit
```

Bounded collections are counted under that lock too: at most **50**
environments, **100** alert rules and **50** automations per project; **200**
members per team. Without the lock, two concurrent creates both see 49 and the
limit is exceeded.

---

## Authentication and sessions

```mermaid
flowchart LR
    subgraph access["access token — 15 min"]
        a1["HS256, pinned"]
        a2["sub · iss · aud · jti · iat · exp"]
        a3["no e-mail, no name"]
    end
    subgraph refresh["refresh token — 30 days"]
        r1["256 random bits, opaque"]
        r2["SHA-256 at rest"]
        r3["rotates on every use"]
        r4["family revoked on reuse"]
    end
    login["POST /auth/login"] --> access
    login --> refresh
    access -->|"expires"| rotate["POST /auth/refresh"]
    rotate --> access
    rotate --> refresh
```

Tokens carry **no personal data**. Need the e-mail or display name? Load the
user. The dev JWT secret is refused outside `dev`/`test` by `JwtSecretGuard`;
any other profile without `NEXUS_JWT_SECRET` fails at startup (ADR-009).

### Login and throttling

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant F as AuthRateLimitFilter
    participant T as LoginThrottle
    participant L as LoginService
    participant DB as PostgreSQL

    C->>F: POST /auth/login
    F->>F: per-IP sliding window: 30/min
    F->>T: key = e-mail AS TYPED
    alt window exhausted (5 / 15 min)
        T-->>C: 429 too_many_attempts + Retry-After
        Note over T,L: no BCrypt comparison at all —<br/>same for unknown addresses
    else allowed
        T->>L: attempt
        L->>DB: load user (may be absent)
        L->>L: exactly one BCrypt comparison
        alt valid
            L->>DB: commit throttle reset + refresh family
            L-->>C: 200 access + refresh
        else invalid
            L->>DB: commit attempt counter
            L-->>C: 401 invalid_credentials
        end
    end
```

Three deliberate properties:

- **One message, one code** for every rejection: `401 invalid_credentials`,
  whether the account exists or not.
- **One BCrypt comparison** per non-throttled path, including unknown e-mails,
  so timing does not enumerate accounts (ROADMAP 1.4).
- **Throttled attempts do none** — that is the point — and the throttle keys on
  the e-mail as typed, never on whether an account exists.

The per-account counters live in PostgreSQL (`login_throttles`), so they are
exact across instances. The per-IP windows live on the rate-limit store
(Redis when configured). A burst test fires 20 parallel logins and asserts
exactly 5 `401` and 15 `429` without deadlocking the pool (ADR-023).

### Refresh tokens

```mermaid
stateDiagram-v2
    [*] --> Active: login / register issues family
    Active --> Rotated: POST /auth/refresh
    Rotated --> Active: new token in the same family
    Active --> Revoked: logout
    Rotated --> Revoked: reuse of the OLD token
    Active --> Revoked: password change / reset / deactivation
    Note right of Revoked: reuse revokes the WHOLE family<br/>and records an audit event
```

- Rotation is unconditional on every use. A rotated token cannot be used again.
- Presenting a rotated token is treated as theft: the entire family is revoked
  and `REFRESH_TOKEN_REUSE_DETECTED` is audited (platform event, no tenant).
- Failures inside the refresh transaction are **returned**, not thrown, so the
  revocations commit; only then is the error raised to the caller.
- Anything that changes credentials or disables the account calls
  `RefreshTokens.revokeAll`.

### External OIDC

One external IdP is supported (ADR-021), Keycloak in compose:

```mermaid
flowchart LR
    tok["Bearer token"] --> alg{"alg"}
    alg -->|HS256| local["Nexus issuer<br/>pinned key"]
    alg -->|RS256 / ES256| ext["External issuer<br/>JWKS, pin issuer + audience"]
    alg -->|other| reject["401 invalid_token"]
    local --> principal["AuthenticatedPrincipal"]
    ext --> lookup{"(issuer, subject) known?"}
    lookup -->|yes| principal
    lookup -->|no| provision["provision a local account<br/>NO linking by e-mail"]
    provision --> principal
```

Each `alg` branch pins its algorithm **and** key type, so algorithm confusion is
impossible. `NEXUS_OIDC_ISSUER` empty means the external branch is off. JWKS is
fetched over HTTPS, except loopback/compose where HTTP is explicitly allowed.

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

---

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

Nothing is hard-deleted through the API. The purge job is deferred (Phase 12).

---

## Event-driven core

Every state-changing action publishes an **integration event**
(`<context>.application.event`). Two `BEFORE_COMMIT` listeners consume it inside
the business transaction, and a relay delivers it to everyone else afterwards.

<p align="center">
  <img src="docs/assets/event-pipeline.svg" alt="One transaction writes the change, the audit row and the outbox row; the relay delivers to in-process consumers and to RabbitMQ" width="100%">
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
<summary><b>All 55 audit event types</b></summary>

| Area | Types |
|---|---|
| Identity (platform, tenant `NULL`) | `USER_REGISTERED`, `LOGGED_IN`, `LOGGED_OUT`, `PASSWORD_CHANGED`, `PASSWORD_RESET`, `ACCOUNT_DEACTIVATED`, `EMAIL_VERIFIED`, `REFRESH_TOKEN_REUSE_DETECTED`, `EXTERNAL_ACCOUNT_PROVISIONED` |
| Organization | `ORGANIZATION_CREATED`, `MEMBER_ADDED`, `ROLE_CHANGED`, `MEMBER_REMOVED` |
| Project | `PROJECT_CREATED`, `PROJECT_VISIBILITY_CHANGED`, `PROJECT_MEMBER_ADDED`, `PROJECT_MEMBER_REMOVED`, `PROJECT_ARCHIVED`, `PROJECT_RESTORED` |
| Issue | `ISSUE_CREATED`, `ISSUE_UPDATED`, `ISSUE_ASSIGNED`, `ISSUE_STATUS_CHANGED`, `ISSUE_TRASHED`, `ISSUE_RESTORED`, `ISSUE_UNASSIGNED_ON_ACCESS_LOSS` |
| Collaboration | `COMMENT_ADDED`, `COMMENT_EDITED`, `COMMENT_DELETED`, `LABEL_CREATED`, `LABEL_UPDATED`, `LABEL_DELETED`, `ISSUE_LABEL_ADDED`, `ISSUE_LABEL_REMOVED` |
| Deployment | `ENVIRONMENT_CREATED`, `ENVIRONMENT_UPDATED`, `ENVIRONMENT_ARCHIVED`, `ENVIRONMENT_RESTORED`, `DEPLOYMENT_REQUESTED`, `DEPLOYMENT_STATUS_CHANGED` |
| Incident | `INCIDENT_OPENED`, `INCIDENT_STATUS_CHANGED`, `INCIDENT_NOTE_ADDED`, `ALERT_RULE_CREATED`, `ALERT_RULE_DISABLED` |
| Team | `TEAM_CREATED`, `TEAM_UPDATED`, `TEAM_ARCHIVED`, `TEAM_RESTORED`, `TEAM_MEMBER_ADDED`, `TEAM_MEMBER_REMOVED` |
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
- The whole request runs in **one transaction opened by the filter**. Every
  service joins it; a failure marks it rollback-only; the response is stored in
  the same commit.
- Same key + same body → the stored status, content type and body are replayed
  with `Idempotent-Replayed: true`. Same key + different body →
  `422 idempotency_key_reused`. Still running → `409
  idempotency_request_in_progress` with `Retry-After: 1`.
- A `5xx` or a `429` is **not stored**: it is transient, and storing it would
  make every retry fail forever. The key is released.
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

---

## Caching and rate limiting

### Cache-aside

Only two things are cached, each with an explicit invalidation point (ADR-033).
`Caches` creates every cache; `CacheAside` does get/load/put with a TTL, a
negative TTL and a maximum size; `invalidateOnWrite` is called after **every**
write to the cached data.

| Cache | Contents | TTL / negative | Max | Invalidation |
|---|---|---|---|---|
| `project-facts` | project key, visibility, archived flag, organization | 30 s / 5 s | 50 000 | every project write |
| `org-membership` | membership plus permission codes | 10 s / 2 s | 100 000 | `membershipChanged` on every membership write |

```mermaid
flowchart LR
    read["read path"] --> hit{"in cache?"}
    hit -->|yes| fast["return"]
    hit -->|no| db[("PostgreSQL")]
    db --> put["put + TTL"]
    write["write path"] --> inv["invalidateOnWrite"]
    inv --> local["local eviction"]
    inv --> bus{"nexus.cache.invalidation"}
    bus -->|local| done[["this instance"]]
    bus -->|redis| all["every instance"]
```

- Organization membership is cached **only in read-only transactions**. A write
  asks the database (ADR-034). Project memberships are never cached: they are
  project-scoped and the `V19` cascade makes stale grants a security problem.
- With more than one instance, invalidation must travel
  (`nexus.cache.invalidation=redis`); otherwise each instance may serve stale
  facts for up to the TTL. `nexus.cache.enabled=false` turns every cache into a
  pass-through, which is how the difference is measured.
- Never a bare `@Cacheable`; never a cache on a write path that needs a lock.

### Rate limits

Four independent layers (ADR-023/035/036/037):

```mermaid
flowchart TD
    req["incoming request"] --> auth{"path is /auth/*?"}
    auth -->|yes| ip["per-IP sliding window<br/>on the shared store"]
    auth -->|no| jwt["JWT validation"]
    ip --> jwt
    jwt --> user["per-user token bucket<br/>200 capacity, 50/s"]
    user --> ctl["controller → access check"]
    ctl -->|"access GRANTED"| tenant["per-tenant token bucket<br/>2000 capacity, 500/s"]
    tenant --> work["do the work"]
    ctl -->|"denied"| deny["404 / 403 — tenant budget not charged"]
```

| Layer | Algorithm | Limit | Key | Store |
|---|---|---|---|---|
| Login throttle | fixed window | 5 attempts / 15 min | e-mail **as typed** | PostgreSQL |
| Auth per-IP | sliding window | login 30/min · register 10/h · forgot 5/15 min · reset 20/15 min · verify 20/15 min · refresh 60/min | client address | rate-limit store |
| Per-user | token bucket | 200 tokens, refill 50/s | principal id | rate-limit store |
| Per-tenant | token bucket | 2000 tokens, refill 500/s | organization id | rate-limit store |

- **The tenant budget is charged only where access is granted**, never from the
  path. Charging before the check would let anyone burn another organization's
  budget with foreign ids (cross-tenant DoS).
- The per-user limit runs **before** idempotency (`+15` vs `+20`), so a refused
  request never opens a transaction or reserves a key.
- Redis implements each decision as **one Lua script** (atomic), using Redis
  `TIME` so all instances share a clock; one key per script, TTL set to
  "indistinguishable from a fresh key".
- A full table **fails open for new keys only** (bounded memory), and cleanup is
  bounded by time, never "every N calls" over an unbounded scan.
- **Redis down = per-instance limits** — never open, never closed. With N
  instances each grants the full budget; that is the documented degradation.
- A `429` is transient: it carries `Retry-After` and is never stored for replay.
- `nexus.rate-limit.store` follows `nexus.realtime.fanout` by default: more than
  one process means `redis`, otherwise each instance grants its own budget.

---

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
| `GET` | `/organizations/{id}/audit-events` | `audit.read` | The trail, newest first |

### Projects

| Method | Path | Permission | Purpose |
|---|---|---|---|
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

---

## Security model

| Concern | Control |
|---|---|
| Authentication | Custom `JwtAuthenticationFilter`: deny-by-default allowlist, exact method + canonical path, `400` for non-canonical paths |
| Access tokens | HS256 pinned both ways, `iss`/`aud`/`jti`/`iat`/`exp` required, 30 s skew, **no PII** in claims |
| External tokens | RS256/ES256 only, `iss`+`aud` pinned, JWKS with refetch cooldown, algorithm confusion impossible |
| Refresh tokens | 256-bit opaque, SHA-256 at rest, rotation, family revocation on reuse, absolute family cap |
| Login | One BCrypt comparison per path; uniform `401`; dummy hash built through the port at startup |
| Credential attacks | Per-account throttle (5/15 min, PostgreSQL) + per-IP sliding windows + mail cooldown; 429 with `Retry-After` |
| Tenant isolation | Tenant from the addressed resource only; one per request; uniform `404`; dedicated tenant-escape tests |
| Authorization | Membership first (`404`), then permission (`403`); re-checked under the organization or project lock |
| Operational writes | Project row lock + membership `FOR SHARE` + visibility re-check under the locks (ADR-043) |
| Data at rest in logs | MDC carries `trace_id`, `span_id`, `user_id`, `tenant_id`, `event_id`; never tokens or passwords |
| Secrets | Dev JWT secret refused outside `dev`/`test` (`JwtSecretGuard`); production must set `NEXUS_JWT_SECRET` |
| Dependency risk | OWASP dependency-check gating at CVSS ≥ 7, with expiring, justified suppressions (ADR-004) |
| Known holes | Access tokens are not individually revocable; a deactivated user's token lives ≤ 15 min. Redis down degrades rate limits to per-instance |

The project does **not** use Spring Security's filter chain — only
`spring-security-crypto` for BCrypt. That is a deliberate decision
(ADR-005/009), revisited when OAuth2 support would come for free.

Tenant-escape testing follows `shared.TenantIsolationIntegrationTest`: a user
with a valid token who belongs to a **different real organization** must get a
response byte-identical (minus timestamp) to the nonexistent-id one; a rejected
write must leave the database untouched; writes are also tried with **wrong
inputs** (stale version), because error paths can run before the tenant check.
The same is done for the other tenant's child id under the caller's own scope.

---

## Data and migrations

Flyway owns the schema; Hibernate runs with `ddl-auto: validate` and never
generates DDL. Migrations are append-only (**next: `V28__`**). Never edit an
applied migration.

| Version | Adds |
|---|---|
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
| `V19` | Project grants bound to the organization membership that authorised them (`ON DELETE CASCADE`) |
| `V20` | `processed_events` and `idempotency_keys` (ADR-028) |
| `V21` | `notifications` + inbox/unread/tenant indexes + `uq_notifications_event_recipient` |
| `V22` | `environments` + per-project uniqueness (ADR-038) |
| `V23` | `deployments` + `deployment_transitions`; partial unique index on in-flight deployments (ADR-039) |
| `V24` | `alert_rules`, `incident_counters`, `incidents`, `incident_timeline` (ADR-040) |
| `V25` | `teams` + `team_members` + `team.manage` (ADR-041) |
| `V26` | `automations` + `automation_runs`; incidents gain `automation_id` (ADR-042) |
| `V27` | `outbox_events.trace_parent`: the W3C `traceparent` of the span that wrote the event, so delivery continues the same trace (9.2) |

Operational caveat ([`docs/operations/flyway-upgrade.md`](docs/operations/flyway-upgrade.md)):
a development build used `V16` for the token index; a database that applied it
will fail `validate` with a checksum mismatch. Read that file before deploying.

---

## Configuration

Defaults live in `apps/api/src/main/resources/application.yml`; the `docker`
profile overrides hostnames and fan-out in `application-docker.yml`.

| Variable | Default | Notes |
|---|---|---|
| `NEXUS_JWT_SECRET` | dev-only value | **Required** outside `dev`/`test`, at least 32 bytes |
| `NEXUS_JWT_EXPIRATION_MINUTES` | `15` | Access-token lifetime |
| `NEXUS_OIDC_ISSUER` | empty | Enables external OIDC when set |
| `NEXUS_OIDC_AUDIENCE` | `nexus-api` | Required `aud` on external tokens |
| `NEXUS_OIDC_JWKS_URI` | empty | HTTPS (HTTP allowed only for loopback/compose) |
| `NEXUS_MAIL_HOST` / `PORT` / `FROM` | `localhost` / `1025` / `Nexus <no-reply@nexus.local>` | SMTP relay |
| `NEXUS_APP_BASE_URL` | `http://localhost:3000` | Base URL used in e-mail links |
| `NEXUS_DB_CONNECTION_TIMEOUT_MS` | `3000` | Hikari connection timeout (pool of 10) |
| `NEXUS_REDIS_HOST` / `PORT` | `localhost` / `6379` | Rate limits, cache bus, fan-out |
| `NEXUS_RABBIT_HOST` / `PORT` / `USER` / `PASSWORD` | `localhost` / `5672` / `nexus` / `nexus_local_dev` | Broker |
| `NEXUS_RUNTIME_ROLES` | `api,worker` | `api`, `worker` or `both` |
| `NEXUS_MESSAGING_ENABLED` | absent (off) | Enables RabbitMQ transport and subscriptions |
| `NEXUS_REALTIME_FANOUT` | `local` | `redis` required with split roles or replicas |
| `NEXUS_CACHE_ENABLED` | `true` | `false` turns caches into pass-through |
| `NEXUS_CACHE_INVALIDATION` | follows fan-out | `redis` across processes |
| `NEXUS_RATE_LIMIT_STORE` | follows fan-out | `redis` across processes |
| `NEXUS_RATE_LIMIT_USER_CAPACITY` / `REFILL` | `200` / `50` | Tokens per user, tokens/second |
| `NEXUS_RATE_LIMIT_TENANT_CAPACITY` / `REFILL` | `2000` / `500` | Tokens per organization, tokens/second |
| `NEXUS_DEPLOYMENT_EXECUTOR` | `simulated` | Real integrations replace the executor |
| `NEXUS_OTLP_METRICS_EXPORT` | `false` | No collector in compose yet |
| `NVD_API_KEY` | — | CI secret for the OWASP scan |
| `SPRING_PROFILES_ACTIVE` | none | `dev` allows the dev secret; `docker` refuses it |

Application properties worth knowing:

| Property | Default | Meaning |
|---|---|---|
| `nexus.security.login-throttle.max-attempts` | `5` | Per e-mail, per window |
| `nexus.security.login-throttle.window` | `15m` | Fixed window |
| `nexus.security.rate-limit.enabled` | `true` | Per-IP filter on public auth routes |
| `nexus.outbox.relay.enabled` | `true` | Off in tests for determinism |
| `nexus.outbox.relay.poll-interval` | `500ms` | Relay polling |
| `nexus.outbox.relay.batch-size` | `100` | Events per drain |
| `nexus.outbox.relay.max-attempts` | `10` | Then the row is dead |
| `nexus.outbox.retention` | `7d` | Delivered rows purged (dead rows kept) |
| `nexus.outbox.cleanup-interval` | `1h` | Retention cleanup, also purges `processed_events` |
| `nexus.messaging.enabled` | absent (off) | RabbitMQ transport; see [Broker transport](#broker-transport) |
| `nexus.deployment.executor` | `simulated` | Executor bean selection |
| `nexus.cache.enabled` | `true` | Cache-aside on/off |
| `nexus.realtime.fanout` | `local` | `local` or `redis` |
| `nexus.rate-limit.store` | follows fan-out | `local` or `redis` |

Production notes:

- The pool is 10 connections. Never call a `REQUIRES_NEW` method from inside a
  transaction on a hot path: each request would hold two connections and a burst
  deadlocks the pool (ADR-023). That is why `ThrottledLogin` commits the
  independent part first.
- Never catch an exception thrown by another `@Transactional` bean and carry on:
  it marks the transaction rollback-only and your writes vanish at commit. Use
  boolean checks (`canSee`, `isMember`, `hasPermission`).
- A test that starts an extra application instance passes properties as
  **command-line args** (builder `.properties()` are lowest precedence) and
  asserts the datasource first — one test once migrated a developer's local DB.

---

## Observability

What is implemented at **9.1**:

```mermaid
flowchart LR
    req["HTTP request"] --> span["server span"]
    req --> mdc["MDC"]
    span --> attrs["user.id · nexus.tenant_id"]
    mdc --> line["log line<br/>trace_id · span_id · u= · t="]
    ev["delivered event"] --> espan["nexus.event.delivery span<br/>event.type · transport · event.id"]
    ev --> timer["timer nexus.event.delivery<br/>event.type · transport · error"]
    espan --> attrs2["user.id · nexus.tenant_id · nexus.event_id"]
    attrs --> backend["OTLP backend — 9.2"]
    timer --> prom["Prometheus — 9.2"]
```

- **One writer for context.** `RequestContextTags` writes `user_id`,
  `tenant_id` and `event_id` to the MDC **and** to the current span
  (`user.id`, `nexus.tenant_id`, `nexus.event_id`). Logs and traces cannot
  disagree. Ids only — never an e-mail or a name.
- **One span and one timer per delivered event**, from the outbox relay and
  from broker listeners (`EventDeliveryObservation`). `event.type` and
  `transport` are low-cardinality metric tags; `event.id` is a span attribute
  only.
- **Log pattern** carries `[nexus-api,<traceId>,<spanId>] [u=<user> t=<tenant>]`
  on every line.
- **Health**: `health` is the only exposed endpoint; `show-details:
  when-authorized`; liveness/readiness groups enabled; readiness includes the
  database. Rabbit and Redis health indicators are **disabled**: both are
  buffered/best-effort, and a DOWN health would pull healthy instances
  (ADR-006/027/032).
- **Metrics**: Micrometer with percentile histograms for HTTP server requests,
  recorded but not exposed (Phase 9.2 moves scraping to a management port).
- **Tracing**: OpenTelemetry bridge, 100 % sampling locally, **export disabled**
  until a collector exists. Enabling it is one property:
  `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT`.

#### Trace continuity (9.2, in flight)

A span that ends at the HTTP response cannot explain what happened after the
commit. The work in the tree threads one trace through the outbox and the
broker, so `HTTP → Postgres → outbox → RabbitMQ → worker` is a single trace:

```mermaid
flowchart LR
    req["request span"] -->|"TraceParents.current()"| w["OutboxWriter<br/>outbox_events.trace_parent"]
    w -->|"V27 column"| r["OutboxRelay<br/>TraceParents.resume()"]
    r --> d["delivery span<br/>child of the request"]
    r -->|"traceparent header"| b["RabbitMQ message"]
    b -->|"resume on delivery"| s["subscriber span<br/>same trace"]
    jdbc["one span per JDBC statement<br/>datasource-micrometer 2.3.1"] --> req
```

- The column is `VARCHAR(55)` and holds a standard W3C `traceparent`
  (`00-<trace>-<span>-<flags>`), so any backend reads it; it is `NULL` for events
  written outside a sampled span.
- `TraceParents` is the only place that serialises or parses it. The relay
  resumes the parent before running consumers, the broker sets it as a message
  header, and the subscription listener resumes it — the delivery span continues
  the original trace instead of starting a new one.
- A span per JDBC statement comes from `datasource-micrometer-spring-boot`
  (Boot 4 has no JDBC observation of its own), so Postgres appears inside the
  request's trace rather than next to it.

**Status, honestly:** this is uncommitted work in the working tree at the time
of writing, with no ADR-045 yet, and **nothing is exported** — there is still no
collector in compose. It is described here because the code is there, not
because 9.2 is done.

Still missing (9.2–9.5): Collector/Prometheus/Grafana/Loki/Tempo in compose,
dashboards, alert rules feeding incidents, custom business metrics. The
`nexus.event.delivery` timer is the hook those dashboards will use.

---

## Testing

```mermaid
flowchart TB
    subgraph proof["what a full run proves"]
        i["integration — 448 tests<br/>Testcontainers PostgreSQL, real Tomcat,<br/>real concurrency, Mailpit, RabbitMQ"]
        u["unit — domain rules, value objects,<br/>services with Mockito"]
        a["architecture — ArchUnit<br/>layering, AFTER_COMMIT, optimistic locking,<br/>audit coverage, automation acyclicity"]
        t["tenant escapes · EXPLAIN assertions · timing ·<br/>outbox delivery · idempotency · realtime"]
    end
    u --> i
    a --> u
    i --> t
```

| Layer | Covers | Command |
|---|---|---|
| Unit | Domain rules, value objects, services with Mockito, cursor codec, exception handlers | `./mvnw -B test -Dgroups='!integration'` |
| Architecture | Layering, listener phases, optimistic-locking discipline, audit coverage, acyclicity | part of the unit job |
| Integration | Real Spring + Tomcat, Testcontainers PostgreSQL, Mailpit, RabbitMQ, Redis, concurrency, tenant escapes, EXPLAIN | `./mvnw -B verify -Dgroups='integration'` |

The suite deliberately contains the tests a demo would skip:

- **tenant escape**: an attacker who is a member of a *different real*
  organization gets a byte-identical `404`, and the database is untouched — also
  with wrong inputs (stale version), because error paths can run before the
  tenant check; the other tenant's child id is also tried under the caller's own
  scope;
- **real races**: optimistic locking over HTTP (10 writers, 20 rounds), duplicate
  registration, issue-number allocation, label attach, last-OWNER demotion,
  two metric samples opening one incident, two deployments to one environment,
  a cancel racing a step;
- **login timing**: medians for unknown e-mail vs wrong password stay between
  0.5× and 2.0× (measured ~1.0× after ROADMAP 1.4);
- **throttle burst**: 20 parallel logins produce exactly 5 `401` and 15 `429`
  without deadlocking the pool;
- **no audit, no action**: a trigger refuses the audit INSERT and the change
  rolls back;
- **outbox**: rolled-back change leaves no row; two relays drain 40 events with
  exactly-once delivery; a failing consumer backs off, then dead; poison is dead
  at once; a paused broker delays but never kills;
- **idempotency**: same key + same body replays and does not repeat the write;
  different body → `422`; `5xx`/`429` release the key;
- **notifications**: the actor is never notified; a recipient who lost access
  gets nothing; leaving the org deletes their notifications there;
- **realtime**: subscriptions are deny-by-default and access is re-checked on
  every outgoing message;
- **mail after commit**: a rolled-back registration sends nothing.

<details>
<summary><b>Verification log — 2026-11-25, roadmap 9.1 + the in-flight 9.2 work</b></summary>

| What was run | Result |
|---|---|
| `JAVA_HOME=<temurin-25> ./mvnw -B clean test -Dgroups='!integration'` | **394 tests, 0 failures, 0 errors**, BUILD SUCCESS |
| `JAVA_HOME=<temurin-25> ./mvnw -B clean verify -Dgroups='integration'` | **448 tests, 0 failures, 0 errors**, BUILD SUCCESS (~6 min, Testcontainers PostgreSQL) |
| Checkstyle | gating in CI (`config/checkstyle/checkstyle.xml`); not run locally for this README |
| OWASP dependency-check | gating at CVSS ≥ 7 in CI; not run locally for this README |

Environment: Temurin **25.0.5.1** (25+37-LTS), macOS, Docker 29.9.2. The tree
under test was the working tree as it stood on 2026-11-25, **including the
uncommitted 9.2 changes** (`TraceParents`, `V27`, the broker `traceparent`
header, the JDBC-span dependency) and the owner's untracked `tests/operational/`
directory. It was copied to a temporary directory before running: the workspace's
`target/` was held by another build, and `clean` refused to delete it.

What that means, precisely: **842 tests green on this tree**, not on `develop`.
Checkstyle and OWASP were not executed here — they are CI gates, and this README
does not claim otherwise.

Always use `./mvnw clean …` when verifying: the IDE writes `.class` files into
`target/` and Maven's incremental build can otherwise skip compilation — a false
"it compiles" (ADR-011).

</details>

---

## Continuous integration

`.github/workflows/ci.yml`, on pushes and PRs to `main`/`develop`, on JDK 25:

```mermaid
flowchart LR
    compile["compile"] --> lint["checkstyle<br/>(gating)"]
    compile --> unit["unit tests"]
    compile --> integ["integration tests<br/>Testcontainers"]
    compile --> sec["OWASP dependency-check<br/>CVSS >= 7 · NVD cache"]
    lint --> build["package"]
    unit --> build
    integ --> build
    sec --> build
    build --> docker["docker build<br/>(main only)"]
```

- `pr-title.yml` enforces Conventional Commits on the PR title; the repo uses
  squash merges, so the PR title *is* the commit message.
- The OWASP job fails fast with a readable message when `NVD_API_KEY` is missing
  or not yet activated, instead of hanging on a rate-limited download. The NVD
  database is restored/saved separately so a failing scan does not throw it away.
- Registry push and deploy are deliberately not wired: there is no target
  environment until Phase 12.

---

## Roadmap

Phases 0–8 and 9.1 are complete; **9.2 is in progress in the working tree**
(trace continuity through outbox and broker — see
[Observability](#observability)). The rest is listed, in order, in
[`docs/ROADMAP.md`](docs/ROADMAP.md).

```mermaid
pie showData
    title Roadmap checkboxes (81 items)
    "done" : 54
    "todo" : 27
```

```mermaid
flowchart LR
    p0["Phase 0<br/>build and run"] --> p1["Phase 1<br/>fix known defects"]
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
    p12 --> p13["Phase 13<br/>load and chaos"]
    p13 --> p14["Phase 14<br/>continuous docs"]

    classDef done fill:#0f766e,stroke:#14b8a6,color:#ecfeff
    classDef active fill:#7c2d12,stroke:#fb923c,color:#ffedd5
    classDef todo fill:#1e293b,stroke:#475569,color:#cbd5e1
    class p0,p1,p2,p3,p4,p5,p6,p7,p8 done
    class p9 active
    class p10,p11,p12,p13,p14 todo
```

Next five, in order:

1. **9.2** Collector, Prometheus, Grafana, Loki, Tempo in compose; trace
   HTTP → Postgres → RabbitMQ → worker → Redis. The trace-continuity half
   (`trace_parent` in the outbox, `traceparent` on the broker, JDBC spans) is
   already in the working tree.
2. **9.3** Dashboards: API rps/latency/errors, DB connections and locks, Redis
   hit rate, RabbitMQ depth/retries/DLQ.
3. **9.4** Alert rules that feed incident auto-creation.
4. **9.5** Custom business metrics: issues created, 409 conflicts, login
   failures, cache hits.
5. **10.1** AI provider abstraction, starting with local Ollama.

---

## Architecture decision records

Every significant decision has a record in [`docs/adr`](docs/adr). All 44
committed records (ADR-045 — trace continuity through the outbox — is referenced
by `V27` but not written yet):

| ADR | Decision |
|---|---|
| [001](docs/adr/ADR-001-modular-monolith.md) | Modular monolith, not microservices |
| [002](docs/adr/ADR-002-optimistic-locking-conditional-update.md) | Optimistic locking via version-conditioned `UPDATE` |
| [003](docs/adr/ADR-003-spring-boot-3-5.md) | Spring Boot 3.5 (superseded by ADR-011) |
| [004](docs/adr/ADR-004-vulnerability-suppression-policy.md) | Vulnerability suppression policy: expiring, justified |
| [005](docs/adr/ADR-005-deny-by-default-authentication.md) | Deny-by-default authentication via an allowlist |
| [006](docs/adr/ADR-006-no-dependency-without-a-code-path.md) | No dependency without a code path |
| [007](docs/adr/ADR-007-password-policy.md) | Password policy: NFC, 72 bytes, no emoji/invisible chars |
| [008](docs/adr/ADR-008-domain-event-listeners-after-commit.md) | Domain-event listeners run after commit |
| [009](docs/adr/ADR-009-jwt-hygiene.md) | JWT hygiene: HS256 pinned, no PII, guarded dev secret |
| [010](docs/adr/ADR-010-validation-error-contract.md) | Stable error codes, English text, sorted field errors |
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
| [023](docs/adr/ADR-023-auth-rate-limits.md) | Per-account throttle, per-IP limits, mail cooldown |
| [024](docs/adr/ADR-024-audit-trail.md) | Audit in the business transaction, append-only, per-tenant read |
| [025](docs/adr/ADR-025-transactional-outbox.md) | Transactional outbox with a polling relay |
| [026](docs/adr/ADR-026-java-25.md) | Java 25 everywhere at once |
| [027](docs/adr/ADR-027-rabbitmq-transport.md) | RabbitMQ transport: queue, retry TTL, DLQ, manual ack |
| [028](docs/adr/ADR-028-idempotency.md) | `processed_events` + `Idempotency-Key`, one transaction per request |
| [029](docs/adr/ADR-029-notifications.md) | In-app notifications, access re-checked at delivery |
| [030](docs/adr/ADR-030-runtime-roles.md) | One artifact, two runtime roles: `api` and `worker` |
| [031](docs/adr/ADR-031-websocket-gateway.md) | STOMP gateway: token in CONNECT, deny-by-default subscriptions |
| [032](docs/adr/ADR-032-realtime-fanout.md) | Redis fan-out when more than one process exists |
| [033](docs/adr/ADR-033-cache-aside.md) | Cache-aside through `Caches`/`CacheAside`, explicit invalidation |
| [034](docs/adr/ADR-034-authorization-cache.md) | Membership cached only in read-only transactions |
| [035](docs/adr/ADR-035-rate-limiting-algorithms.md) | Token bucket and sliding window, bounded keys, injected `Clock` |
| [036](docs/adr/ADR-036-distributed-rate-limits.md) | One Lua script per decision; Redis down = per-instance limits |
| [037](docs/adr/ADR-037-auth-limits-on-the-distributed-store.md) | `/auth/*` per-IP sliding windows on the same store |
| [038](docs/adr/ADR-038-environments.md) | Environments per project, policy on `tier`, never deleted |
| [039](docs/adr/ADR-039-deployment-engine.md) | Step-by-step deployments, status-conditioned transitions |
| [040](docs/adr/ADR-040-incident-management.md) | Incidents from samples, one unresolved per rule |
| [041](docs/adr/ADR-041-teams.md) | Teams backed by organization memberships |
| [042](docs/adr/ADR-042-automations.md) | Closed trigger/action enums, claimed runs, acyclic graph |
| [043](docs/adr/ADR-043-operational-write-locks.md) | Project row lock + membership `FOR SHARE` for operational writes |
| [044](docs/adr/ADR-044-request-context-in-logs-and-traces.md) | Request context in logs **and** spans; one span per event |

---

## Known gaps and review notes

Honest list, in the spirit of the project's own rules. None of this is hidden
behaviour — it is work not done yet, or documentation that lags the code.

```mermaid
quadrantChart
    title Known gaps: impact vs effort
    x-axis low effort --> high effort
    y-axis low impact --> high impact
    quadrant-1 plan properly
    quadrant-2 do next
    quadrant-3 tidy up
    quadrant-4 postpone
    Simulated executor: [0.52, 0.88]
    Observability stack: [0.80, 0.66]
    Broker opt-in: [0.20, 0.74]
    Tokens not revocable: [0.70, 0.40]
    No OpenAPI spec: [0.38, 0.56]
    Stale docs: [0.14, 0.26]
    No load numbers: [0.86, 0.30]
```

**Functional gaps**

- **Deployments are simulated.** `SimulatedDeploymentExecutor` builds and
  deploys nothing; every step succeeds unless the release string carries
  `+fail-verify` / `+fail-deploy` / `+fail-rollback`. The state machine, worker,
  timeline, rollback and cancel paths are real and tested; the integration with
  a CI/CD system is not.
- **The broker is opt-in.** `nexus.messaging.enabled` is **absent** from
  `application.yml`, and the `@ConditionalOnProperty(..., havingValue = "true")`
  beans do not match a missing property. So the default (and the compose `app`
  profile) delivers every consumer locally through the outbox relay; RabbitMQ is
  only used with `NEXUS_MESSAGING_ENABLED=true`. Consequence: the
  `worker consumes RabbitMQ` comment in `docker-compose.yml` is wrong for the
  default configuration.
- **No observability stack** (9.2–9.5): no collector, dashboards, alert rules or
  business metrics. Traces are produced and stitched across outbox and broker,
  but **export is disabled**, so nothing leaves the process. Metrics are
  recorded but not scrapeable through a management port. Dead outbox rows still
  need a human; `backlog()` is the only signal.
- **Access tokens are not individually revocable.** Deactivation and password
  changes revoke refresh sessions; an already-issued access token remains valid
  for up to 15 minutes.
- **Rate limits degrade with Redis down** to per-instance budgets. With N
  instances, the effective per-user and per-tenant limits are N × the configured
  one. This is documented and deliberate (never open, never closed), but not
  exact.
- **Registration still reveals an existing e-mail** through
  `409 email_already_in_use`, an accepted trade-off documented in ADR-019,
  mitigated by the per-IP limit.
- **`login_throttles` grows** with distinct submitted e-mails that never log in
  successfully; successful logins delete their row, but there is no scheduled
  purge for the rest.
- **No OpenAPI/springdoc spec** is committed (ROADMAP 12.1), so the API
  reference above is maintained by hand and by tests, not generated.
- **No purge** for trashed issues or archived projects (Phase 12). Realtime has
  no replay: it is best-effort, and the database is the truth.
- **Not started:** AI tool-calling (Phase 10), web client (Phase 11), Kubernetes
  and Terraform (Phase 12), load/chaos numbers (Phase 13).

**Documentation that lags the code**

- [`docs/architecture/system-context.md`](docs/architecture/system-context.md)
  still describes **Sprint 0**: it says permissions and project membership are
  not enforced and that RabbitMQ is absent. Both are wrong now
  (ADR-013/014/022/025/027).
- **ADR-024 says 30 event types** (its own update after 4.5); `AuditEventType`
  now has **55**. The ADR's historical first line ("16 event types") is older
  still.
- **ADR-027 says `nexus.messaging.enabled` defaults to `true`**; the code
  defaults to off, as described above. One of the two must change.
- **`V27` cites ADR-045, which does not exist yet.** The migration and the
  trace-continuity code are in the working tree; the record that explains the
  decision is not. Until it is written, the only description is the Javadoc of
  `TraceParents` and the comment at the top of `V27`.
- **9.2 is half-landed and uncommitted.** `TraceParents`, the `trace_parent`
  column, the broker header and the JDBC-span dependency are working-tree
  changes; `docs/ROADMAP.md` still shows 9.2 unticked, which is correct until
  they merge.
- `application.yml` still carries `info.app.milestone:
  sprint-0-engineering-foundation`, and the bottom comment of
  `docker-compose.yml` says RabbitMQ is "not here yet" while the service above
  it exists.
- Some Javadocs understate later phases. The behaviour is correct; the prose is
  stale.

**Small code observations**

- `Email`, `Slug` and `ProjectKey` call `toLowerCase()` / `toUpperCase()`
  **without `Locale.ROOT`**, although the project rule requires it. It passes on
  a `pt_BR` machine and breaks under a Turkish default locale (`I`/`ı`).
  Verified in all three value objects on 2026-11-25; not fixed here to avoid
  touching unrelated code.
- `AuditEventType` is a single flat enum with area comments. That is fine at 55
  values, but the next domain will make the audit → coverage mapping harder to
  read; splitting by area would not change the stored names.
- The compose `app` profile does not set `NEXUS_MESSAGING_ENABLED`, so its
  `worker` uses the local relay. If the intent is to exercise the broker in
  compose, set it explicitly on both services.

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




