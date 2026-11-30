<p align="center">
  <img src="docs/assets/nexus-banner.svg" alt="NEXUS — Distributed Engineering and Operations Platform: twelve bounded contexts plus a shared kernel in one modular monolith" width="100%">
</p>

# NEXUS

NEXUS is a **multi-tenant platform for engineering and operations teams**. Each organization has
its own projects, issues, deployments, incidents, teams and automations. An optional AI assistant
answers questions about a project using only what the person asking can already see.

The backend is a **modular monolith**: twelve bounded contexts, one codebase and one database. The
focus is on what usually goes wrong in this kind of system: data leaking between tenants, lost
events, duplicate effects, race conditions and failing dependencies. The main guarantees name the
tests behind them, and [known gaps](docs/known-gaps.md) lists what is missing.

| | |
|---|---|
| **Backend** | Java 25, Spring Boot 4.2, PostgreSQL 16 with pgvector, Redis 7. RabbitMQ 4.1 is optional |
| **Web client** | Next.js 16 and TypeScript. Accounts, organizations, members, projects, issues and comments, plus a dashboard and notifications, with light and dark themes (ADR-068 to ADR-070) |
| **Status** | Phases 0 to 11 and 13 are done. So is 12, except Terraform (12.4, deferred). Phase 14 (documentation) is done. Phases 13 and 14 **are not on `main` yet** |
| **Production** | **It has never run in production, and it does not deploy software yet:** deployments are simulated |
| **License** | [Proprietary, all rights reserved](LICENSE) |

**Contents:** [Quick start](#quick-start) · [Architecture](#architecture) · [Decisions](#decisions)
· [Implementation](#implementation) · [Testing](#testing) · [Security](#security) ·
[Observability](#observability) · [Performance](#performance) · [Chaos](#chaos) ·
[Production](#production) · [All documentation](#all-documentation)

## Quick start

You need Docker with Compose v2, JDK 25, `bash`, `curl` and `jq`. From the repository root:

```bash
bash scripts/bootstrap.sh      # once: downloads the Maven wrapper
docker compose up -d           # PostgreSQL, Redis, Mailpit, Keycloak and RabbitMQ
cd apps/api && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Then, in another terminal, register, log in and create your first issue:

<!-- quick-start:begin -->
```bash
API=${API:-http://localhost:8080}
EMAIL="dev-$(date +%s)@example.com"
post() { curl -sS --fail-with-body -X POST "$API$1" -H 'Content-Type: application/json' -H "Authorization: Bearer ${TOKEN:-}" -d "$2"; }

curl -sS --fail-with-body -X POST "$API/auth/register" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"correct horse battery staple\",\"displayName\":\"Dev\"}"
TOKEN=$(curl -sS --fail-with-body -X POST "$API/auth/login" -H 'Content-Type: application/json' \
  -d "{\"email\":\"$EMAIL\",\"password\":\"correct horse battery staple\"}" | jq -r .accessToken)

ORG=$(post /organizations "{\"name\":\"Acme\",\"slug\":\"acme-$(date +%s)\"}" | jq -r .id)
PROJECT=$(post /projects "{\"organizationId\":\"$ORG\",\"name\":\"Platform\",\"key\":\"ENG\"}" | jq -r .id)
post /issues "{\"projectId\":\"$PROJECT\",\"title\":\"First issue\"}" | jq .
```
<!-- quick-start:end -->

- **More API calls:** the [API tour](docs/reference/tour.md).
- **E-mails:** they arrive in Mailpit, at `http://localhost:8025`.
- **The web client:** [`apps/web/README.md`](apps/web/README.md).
- **The api and worker as separate containers:**
  ```bash
  export NEXUS_JWT_SECRET="$(openssl rand -base64 48)"
  docker compose --profile app up -d --build
  ```

Compose publishes its ports on `127.0.0.1` only. Its passwords are for development.

## Architecture

```mermaid
flowchart LR
    browser["Browser"] --> web["web<br/>Next.js"]
    client["API client"] --> api
    web --> api["api<br/>REST and STOMP"]
    api --> pg[("PostgreSQL<br/>data, audit and outbox")]
    worker["worker<br/>delivers events"] --> pg
    api <--> redis[("Redis<br/>limits and Pub/Sub")]
    worker <--> redis
    worker -.->|optional| rabbit[["RabbitMQ"]]
```

- **One image, two roles.** The api handles requests, and the worker delivers events. They never
  call each other. Locally, one process does both (ADR-030).
- **Strict boundaries.** A context can only use another context's application layer and
  integration events. ArchUnit tests check this.
- **Events are not lost.** Each event is saved in the same transaction as the change that caused
  it. It is then delivered at least once, and consumers skip events they have already handled.
  **Events that keep failing are kept and raise an alert where monitoring runs.**
- **The server decides the tenant.** It is the organization that owns the requested resource. It
  never comes from a header or a token (ADR-022).

**More:** [system context](docs/architecture/system-context.md),
[container view](docs/architecture/container-view.md) and
[architecture in detail](docs/reference/architecture.md).

## Decisions

All decisions are in the [ADR index](docs/adr/README.md). These shape the system most:

| Decision | Why |
|---|---|
| [Modular monolith](docs/adr/ADR-001-modular-monolith.md) | Clear boundaries without the cost of running separate services |
| [Tenant from the resource](docs/adr/ADR-022-tenant-context.md) | A client cannot choose which tenant it acts in |
| [Transactional outbox](docs/adr/ADR-025-transactional-outbox.md) | A saved change never loses its event |
| [Idempotency](docs/adr/ADR-028-idempotency.md) | Retries do not repeat their effects |
| [Checks under locks](docs/adr/ADR-043-operational-write-locks.md) | A permission cannot be lost between the check and the write |
| [Local-first AI with read-only tools](docs/adr/ADR-049-ai-provider-and-security-model.md) | The model is untrusted and never reads the database directly |
| [Resilience from chaos findings](docs/adr/ADR-066-resilience-from-chaos-findings.md) | Each fix addresses a measured failure |

## Implementation

| Area | What it does |
|---|---|
| **Identity** | Registration, login, rotating sessions, e-mail verification, password reset and one optional OIDC provider |
| **Organizations and teams** | Roles, permissions, members and teams |
| **Projects and issues** | Private projects, issue workflow, comments, labels, text search and trash |
| **Deployments** | Environments, step-by-step deployments, rollback and cancellation, **with a simulated executor** |
| **Incidents** | Alert rules, metric samples, a timeline and incidents opened by platform alerts |
| **Automations** | Reactions to deployments and incidents, run once per event |
| **Audit, notifications and realtime** | An append-only trail, an in-app inbox and live updates that carry only ids |
| **AI assistant** (optional) | Read-only questions about a project, with optional search by meaning. Uses a local Ollama model |

**More:** [features and business rules](docs/reference/business-rules.md),
[domain model](docs/reference/domain-model.md), [events](docs/reference/events.md),
[API guide](docs/reference/api.md) and the [OpenAPI contract](docs/api/openapi.json).

## Testing

```bash
cd apps/api && ./mvnw clean verify                          # needs Docker
cd apps/web && npm ci && npm test && npm run build
infrastructure/kubernetes/test/kind-e2e.sh                  # needs kind: cluster and browser tests
```

- **Real dependencies.** Integration tests run against real PostgreSQL, never an in-memory
  database. Tests that need Redis, RabbitMQ or an e-mail server use real ones too.
- **Tenant attacks on every route.** A test reads the API contract and attacks every operation
  that takes an id. Another tenant's id must look exactly like one that does not exist, and
  nothing may be written.
- **Race conditions.** Tests repeat real concurrent requests to catch problems that a single
  request cannot show.
- **Architecture rules.** Tests check boundaries, migrations, audit coverage, runbooks and the
  ADR index.
- **Mutation testing, by hand.** For key protections, we remove the protection and check that a
  test fails. The ADRs record the results, including misses.

**Latest full backend run:** `./mvnw clean verify` on 2026-11-30, run locally: **1,170 tests, 0 failures, 4
skipped**.

**CI** (`.github/workflows/ci.yml`) runs linting, backend and web tests, dependency, secret and
image scans, and the Kubernetes end-to-end test. A push to `develop` or `main` that passes also
publishes the images. **CI has been unavailable since 2026-11-27 because of a billing problem, so
later work has only been checked locally.**

**More:** [what the tests prove](docs/reference/testing.md).

## Security

- **Closed by default.** Every route needs a login unless it is on a short public list that a
  test checks.
- **Other tenants' data looks like it does not exist.** The response is the same 404 as for an id
  that does not exist.
- **Access is checked again where it matters:** under the locks for operational writes, for every
  realtime message, and every time the assistant uses a tool.
- **Stolen refresh tokens are detected.** Reusing an old one ends that session, except in the
  short window that the threat model explains.
- **Browser JavaScript never sees session tokens.** They are kept in `httpOnly` cookies.

**The main open risk:** PostgreSQL does not separate tenants itself. The application does, so one
query without the right filter could leak data. The
[threat model](docs/security/threat-model.md) covers this and the other risks, and names the test
behind each control. AI has its own [test catalogue](docs/security/ai-security-tests.md).

**To report a vulnerability,** see [SECURITY.md](SECURITY.md).

## Observability

- **One trace from request to event.** It follows a request through the database, the outbox and
  RabbitMQ to the worker. Logs carry the same ids, and never e-mails or names.
- **Dashboards and alerts are in the repository.** Every alert has a
  [runbook](docs/operations/runbooks.md), and a test checks that.
- **Alerts can open incidents** in Nexus itself, once that is configured.

Monitoring is optional locally and **is not set up in Kubernetes**. To run it, see
[observability](docs/operations/observability.md).

## Performance

These results are for **one api instance** with 2 CPUs and 1 GiB of memory, in a
[lab on one laptop](docs/performance/2026-11-27-tuning.md) where k6 ran on its own CPUs. Each cell
shows **run 1 / run 2**. Read the report's environment section before using these numbers.
**They compare versions of Nexus and do not predict production capacity.**

| Virtual users | | Requests per second | p95 | Failed |
|---|---|---|---|---|
| 1,000 | before tuning | 1,033 / 1,005 | 64 / 153 ms | 0 % |
| 1,000 | **after** | 1,043 / 1,045 | **9.3 / 9.5 ms** | 0 % |
| 5,000 | before tuning | 799 / 397 | 7.4 / 18.7 s | 0 / 0.15 % |
| 5,000 | **after** | **1,189 / 1,220** | 4.0 / 4.0 s | 0 % |

**At 5,000 users, the CPU is the limit.** Most requests succeed, but they take seconds. At 10,000
users, 5 to 6 % fail even after tuning. The tests were run **before** the resilience changes in
ADR-066 and have not been repeated since.

## Chaos

The [chaos lab](docs/chaos/2026-11-27-chaos.md) caused nine kinds of failure, twice before the
fixes and [twice after](docs/chaos/2026-11-27-resilience.md). **It lost no acknowledged write in
any of the 36 experiments.**

| Failure | Before | After (run 1 / run 2) |
|---|---|---|
| Redis hung: p99 | 2,008 ms | 254 / 254 ms |
| Redis hung: most events waiting | 1,940 | 14 / 11 |
| Database disk full: 500 responses | 325 and 108 in the two runs | 0 / 0. Writes still fail, with a 503 |
| Worker stopped | No alert | Alert pending after 69.5 / 72.7 s |
| An api instance lost | Almost no traffic for 10 s | About 45 requests per second, down from 98, for 7 / 10 s |

Unless the table says otherwise, "before" is the second of the two runs. Losing an api instance is
**better but not solved**. The exercises have [post-mortems](docs/incidents/README.md).

## Production

**Nexus has never run in production.** What exists:

- **Kubernetes manifests** with restricted pods, incoming traffic blocked by default, autoscaling
  and rolling updates. They have been tested on kind only ([guide](infrastructure/kubernetes/README.md)).
- **Images** that are scanned before they are published, and deployed by digest
  ([guide](docs/operations/images.md)).
- **Zero-downtime migrations,** with a test for unsafe changes and steps for recovering from a
  failed index ([guide](docs/operations/migrations.md)).

**What is missing** includes a cloud environment, backups, monitoring in Kubernetes, and
encrypted connections to the database and Redis. [Known gaps](docs/known-gaps.md) has the full
list.

## All documentation

| Looking for | Go to |
|---|---|
| What comes next | [ROADMAP](docs/ROADMAP.md) |
| What is missing | [Known gaps](docs/known-gaps.md) |
| Why it works this way | [ADRs](docs/adr/README.md) |
| How it works in detail | [Reference](docs/reference/README.md) |
| What to do when an alert fires | [Runbooks](docs/operations/runbooks.md) |
| Configuration | [Variables and properties](docs/reference/data-and-configuration.md#configuration) |
| Setting up AI | [AI guide](docs/operations/ai.md) |
| Engineering notes | [Learning notes](docs/learning/README.md) |
| How to contribute | [CONTRIBUTING](CONTRIBUTING.md) and the [definition of done](docs/architecture/definition-of-done.md) |

This repository is private, and the code is [proprietary](LICENSE): access does not grant
permission to use, copy or share it.
