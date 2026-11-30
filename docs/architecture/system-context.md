# System context (C4 level 1)

**Last checked against the code:** 2026-11-30, revision `62ffc27`.

Nexus as a single box: who uses it and which external systems it talks to. The processes inside
the box are in [container-view.md](container-view.md) (C4 level 2). The module structure is in
[ADR-001](../adr/ADR-001-modular-monolith.md).

## Diagram

Solid lines are always in use. Dotted lines are optional and off by default in
`application.yml`.

```mermaid
flowchart LR
    member["Team member<br/>projects, issues, deployments, incidents"]
    admin["Organization owner / admin<br/>members, roles, audit trail"]
    client["API client<br/>REST and STOMP, e.g. metric samples"]
    operator["Platform operator"]

    nexus["<b>Nexus</b><br/>multi-tenant engineering<br/>and operations platform"]

    smtp["SMTP server<br/>account e-mails"]
    idp["OIDC provider<br/>one external issuer"]
    ollama["Ollama<br/>chat and embedding models"]
    obs["Observability stack<br/>collector, Prometheus, Alertmanager,<br/>Tempo, Loki, Grafana"]

    member -->|browser or API| nexus
    admin -->|API| nexus
    client -->|HTTPS, WebSocket| nexus
    nexus -->|SMTP| smtp
    nexus -.->|fetches signing keys| idp
    nexus -.->|prompts, issue text| ollama
    nexus -.->|OTLP traces, metrics, logs| obs
    obs -.->|alert webhook| nexus
    operator -.->|dashboards| obs
```

PostgreSQL, Redis, RabbitMQ and Mimir hold only Nexus' own data, so they are inside the box. They
appear in the container view.

## What is built, and what is not

| Element | Status |
|---|---|
| Browser users | Built: `apps/web` (Phase 11, ADR-057/058/068). It covers accounts, organizations, members (list and add), projects, issues, labels (create, and put on issues), comments, notifications (ADR-070) and a read-only dashboard (ADR-069). Everything else is API only |
| API clients | Built: REST under the checked-in contract (ADR-051), and STOMP on `/ws` (ADR-031) |
| Permissions | Built and enforced: organization RBAC (ADR-013), project visibility (ADR-014) and tenant context (ADR-022) |
| SMTP | Built, best effort, after commit (ADR-019). Compose and kind use a test sink, not a real mail provider |
| OIDC provider | Built, optional: off unless an issuer is configured. The compose `docker` profile uses Keycloak (ADR-021) |
| Ollama | Built, optional: `nexus.ai.provider=none` by default. A cloud model provider is **not** supported and needs its own ADR (ADR-049) |
| Observability stack | Built for local development, opt-in (`--profile observability` and the `otel` Spring profile, ADR-045). The Kubernetes manifests do **not** deploy or configure it |
| Deployment targets | **Not built.** Deployments run a simulated executor (ADR-039): Nexus does not deploy to any real system |
| Cloud infrastructure | **Not built.** Terraform (ROADMAP 12.4) is deferred. The Kubernetes manifests were tested on kind only (ADR-062) |

This table is deliberate. A context diagram that does not say what is missing misleads its
reader. Update it in the same PR that adds or removes an external system.
