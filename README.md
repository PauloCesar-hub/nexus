# NEXUS — Distributed Engineering & Operations Platform

Production-oriented multi-tenant platform designed and implemented to explore
distributed systems, event-driven architecture, observability, security,
reliability, performance engineering and AI-assisted operations.

Conceptual inspiration: Linear + GitHub + Datadog + PagerDuty + Slack + AI —
implementation is our own.

## Status

**Current milestone: Sprint 0 foundation + first vertical slice (Identity → Organization → Project → Issue).**

Implemented: register/login/`GET /me`, organizations, projects, issues with
version-checked status changes (see ADR-002). Not yet: refresh/logout
(`501` stubs), granular permissions, audit log, outbox/RabbitMQ, realtime,
frontend. Nothing has been compiled or run against Maven yet - see the note
below. We are deliberately *not* building microservices or a polished frontend. See [`docs/adr/ADR-001-modular-monolith.md`](docs/adr/ADR-001-modular-monolith.md)
for why, and [`docs/architecture/system-context.md`](docs/architecture/system-context.md)
for the C4 context view of where this is going.

## Architecture at a glance

```
                 NEXUS
                   │
          ┌────────┴────────┐
          │    API Core     │
          │   Spring Boot   │
          └────────┬────────┘
                   │
       ┌───────────┼────────────┐
       │           │            │
    Identity    Organization  Project / Issue
       │           │            │
       └───────────┼────────────┘
                   │
             PostgreSQL
```

A **modular monolith** today. Evolution path, only when justified by real
constraints (not novelty):

```
Modular Monolith → Event-driven → Workers → Selective extraction → Distributed
```

## Stack (Sprint 0)

| Concern         | Choice                                   |
|-----------------|-------------------------------------------|
| Backend         | Java 21 + Spring Boot 3.3.x (LTS line)     |
| Database        | PostgreSQL                                 |
| Migrations      | Flyway                                     |
| Cache           | Redis                                      |
| Observability   | Spring Actuator + Micrometer → Prometheus  |
| Containers      | Docker / Docker Compose                    |
| CI              | GitHub Actions                             |

Messaging (RabbitMQ), realtime (WebSocket + Redis Pub/Sub), Kubernetes,
Terraform, AI tooling, and everything else in the long-term stack are
intentionally **not** part of Sprint 0. They arrive when there's a real
bounded context that needs them (see `docs/adr/` as each one lands).

## Repository layout

```
nexus/
├── apps/
│   ├── web/            # intentionally empty in Sprint 0 — backend first
│   └── api/             # Spring Boot modular monolith
├── packages/
├── infrastructure/
│   ├── docker/
│   ├── kubernetes/
│   └── terraform/
├── docs/
│   ├── architecture/
│   ├── adr/
│   ├── security/
│   ├── operations/
│   ├── performance/
│   ├── incidents/
│   ├── learning/        # engineering notebook, not a portfolio page
│   └── api/
├── tests/
│   ├── load/
│   ├── chaos/
│   └── e2e/
└── scripts/
```

## Running locally (Sprint 0 scope)

```bash
# 1. Start infra (Postgres + Redis)
docker compose up -d

# 2. Run the API
cd apps/api
./mvnw spring-boot:run
```

Health check: `GET http://localhost:8080/actuator/health`

> **Note on this environment:** this scaffold was generated in a sandbox with
> no network access to Maven Central, so the Maven build has **not** been
> compiled/verified here. Run `./mvnw -q compile` locally or let CI (which has
> normal internet access) do the first real build, and fix anything that
> doesn't line up with the exact Spring Boot BOM version you pin.

## Definition of Done

A feature is not done because "it worked on my machine". See
[`docs/architecture/definition-of-done.md`](docs/architecture/definition-of-done.md).

## Contributing

See [`CONTRIBUTING.md`](CONTRIBUTING.md) for branching model and commit
conventions, and [`SECURITY.md`](SECURITY.md) for how to report
vulnerabilities.

## License

MIT — see [`LICENSE`](LICENSE).
