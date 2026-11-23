# System Context — C4 Level 1

## Scope

This is the C4 **Context** view: Nexus as a single box, its users, and the
external systems it depends on or will depend on. Internal module structure
is out of scope here — see `docs/adr/ADR-001-modular-monolith.md` for that,
and future `docs/architecture/container-view.md` (C4 Level 2) once there's
enough surface area (Sprint 0 doesn't have a worker/queue yet, so a
container diagram would be mostly aspirational).

## Diagram

```mermaid
C4Context
    title Nexus — System Context (Sprint 0)

    Person(engineer, "Engineer / Team Member", "Uses Nexus to manage projects, issues, and (later) deployments and incidents")
    Person(admin, "Org Admin", "Manages organization membership, roles and permissions")

    System(nexus, "Nexus", "Distributed Engineering & Operations Platform. Currently a modular monolith: Identity, Organization, Project, Issue.")

    SystemDb_Ext(postgres, "PostgreSQL", "Primary source of truth for all bounded contexts")
    System_Ext(redis, "Redis", "Cache and (later) cross-instance pub/sub coordination")

    System_Ext(rabbitmq, "RabbitMQ", "Not yet integrated — arrives with the event-driven phase (project brief, section 13)")
    System_Ext(otelCollector, "OpenTelemetry Collector / Prometheus / Grafana / Loki / Tempo", "Not yet deployed — Sprint 0 exposes metrics/traces locally via Actuator + OTLP export, no collector running yet")
    System_Ext(llmProvider, "LLM Provider (Ollama, later cloud)", "Not yet integrated — arrives with the AI bounded context (project brief, section 23), tool-calling only, no direct DB access")

    Rel(engineer, nexus, "Uses", "HTTPS / WebSocket (WebSocket not yet implemented)")
    Rel(admin, nexus, "Manages org, roles, permissions", "HTTPS")

    Rel(nexus, postgres, "Reads/writes", "JDBC")
    Rel(nexus, redis, "Caches, session/rate-limit state", "RESP")

    Rel(nexus, rabbitmq, "Publishes/consumes domain events (planned)", "AMQP")
    Rel(nexus, otelCollector, "Exports metrics & traces (planned collector; OTLP export config already present)", "OTLP")
    Rel(nexus, llmProvider, "Tool-calling only, tenant-scoped (planned)", "HTTP")
```

## Current reality vs. target (be honest about the gap)

| Element                        | Sprint 0 status                                             |
|---------------------------------|--------------------------------------------------------------|
| Engineer / Org Admin users       | Identity (register/login/`GET /me`), Organization (create, membership-checked read), Project and Issue (create/read, tenant-checked through the Issue -> Project -> Organization chain) are implemented. Granular permissions (`roles` <-> `permissions`) are NOT enforced anywhere yet - checks are membership-only |
| Nexus (API Core)                | Spring Boot app boots, Actuator health/metrics live, Flyway-managed schema exists |
| PostgreSQL                       | ✅ Running via `docker-compose.yml`, schema in `V1__init.sql`  |
| Redis                            | ✅ Running via `docker-compose.yml`; **not** an API dependency until a feature uses it (ADR-006) |
| RabbitMQ                         | ❌ Not present — arrives with Section 13 (event-driven architecture) |
| OTel Collector / Prometheus / Grafana / Loki / Tempo | ❌ No collector/dashboards deployed yet — app exports OTLP + Prometheus scrape endpoint, nothing scrapes/collects it yet |
| LLM provider                     | ❌ Not present — arrives with Section 23 (AI), after tool-authorization model exists |

Keeping this table in the doc (instead of only the diagram) is deliberate:
a context diagram that shows the *target* architecture without flagging
what's actually implemented is misleading to anyone reading this repo,
including future-us.

## Related

- `docs/adr/ADR-001-modular-monolith.md` — why the box is one deployable, not nine
- `docs/architecture/definition-of-done.md` — what "done" means for any given slice of this system
