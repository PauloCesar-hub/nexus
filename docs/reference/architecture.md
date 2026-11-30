# Architecture in detail

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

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
    otel["OTLP collector<br/>optional"]

    engineer --> api
    admin --> api
    api --> pg
    worker --> pg
    api --> redis
    worker --> redis
    worker --> rabbit
    api -.->|JWKS| idp
    api -->|after commit| smtp
    api -.->|spans, metrics| otel
    operator -.-> api
```

### Runtime topology

<p align="center">
  <img src="../assets/runtime-topology.svg" alt="One image runs as an API instance and a worker instance, backed by PostgreSQL, Redis, RabbitMQ, Mailpit and an optional OIDC provider" width="100%">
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

### The twelve contexts

`architecture.LayeringArchitectureTest` lists every context; a new package at
`com.nexus.api.<name>` fails the build until it is added there.

| Context | Owns | Uses (application layer only) |
|---|---|---|
| `identity` | users, credentials, JWT, refresh families, account tokens, external identities | - |
| `organization` | organizations, memberships, roles, permissions | identity |
| `project` | projects, visibility, project members | organization, identity |
| `issue` | issues, statuses, comments, labels | project, organization, identity |
| `deployment` | environments, deployments, transitions | project |
| `incident` | alert rules, incidents, timeline, counters, metric history | project, deployment |
| `team` | teams and members | organization, identity |
| `automation` | automations and runs | project, deployment, incident |
| `notification` | per-user notifications | issue, project, and events from organization |
| `realtime` | STOMP sessions, destinations, fan-out | identity, issue, project |
| `audit` | append-only trail, filtered listing | organization, and events from seven others and `ai` |
| `ai` | assistant, tools, issue retrieval | project, issue, deployment, incident, audit |
| `shared` | kernel: security, outbox, idempotency, cache, rate limits, pagination, errors, mail | no context (checked by a test) |

This table comes from the Java imports as of 2026-11-30. "Uses" includes events.

```mermaid
flowchart LR
    organization --> identity
    project --> organization
    issue --> project
    team --> organization
    deployment --> project
    incident --> deployment
    automation --> incident
    notification --> issue
    realtime --> issue
    ai --> issue
    ai --> incident
    ai --> audit
    audit --> organization
```

The diagram shows only the main dependencies. The table has all of them. Events consumed by
`audit` are not drawn, and every context may use `shared`.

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
  <img src="../assets/request-pipeline.svg" alt="Filter order: per-IP auth limits, JWT authentication, per-user token bucket, idempotency key, then controller, application service, adapter and PostgreSQL" width="100%">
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
