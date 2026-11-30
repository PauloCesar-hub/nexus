# Container view (C4 level 2)

**Last checked against the code:** 2026-11-30, revision `62ffc27`.

The processes and data stores that make up Nexus, and who talks to whom. "Container" is the C4
term for a separately running unit, not only a Docker container. For people and external systems,
see [system-context.md](system-context.md).

The backend is **one image and one schema** (ADR-001). `nexus.runtime.roles` makes a process an
api, a worker or both (ADR-030). The default is both, so local development needs one process.
This page shows the split that compose and Kubernetes use.

## Core: always in use

```mermaid
flowchart LR
    browser["Browser"]
    client["API client"]

    web["<b>web</b><br/>Next.js BFF, server.mjs<br/>holds the session cookies"]
    api["<b>api</b><br/>Spring Boot, role api<br/>REST and STOMP"]
    worker["<b>worker</b><br/>same image, role worker<br/>outbox relay, consumers"]
    smtp["SMTP server"]
    pg[("<b>PostgreSQL 16 + pgvector</b><br/>source of truth, outbox,<br/>audit, issue vectors")]
    redis[("<b>Redis 7</b><br/>rate limits, Pub/Sub")]

    browser -->|HTTPS, SSE| web
    web -->|HTTP, STOMP| api
    client -->|HTTPS, WebSocket| api
    api -->|e-mail after commit| smtp
    api -->|JDBC| pg
    api <-->|limits, Pub/Sub| redis
    worker -->|JDBC| pg
    worker <-->|Pub/Sub| redis
```

## Optional: off until configured

```mermaid
flowchart LR
    alertmanager["Alertmanager"]
    api["<b>api</b>"]
    worker["<b>worker</b><br/>plus the issue indexer"]
    mimir[("<b>Mimir</b><br/>one tenant per organization")]
    idp["OIDC provider"]
    ollama["Ollama"]
    collector["OTLP collector"]
    rabbit[["<b>RabbitMQ 4.1</b><br/>event queues, retries, DLQ"]]

    alertmanager -.->|webhook| api
    api -.->|metric history| mimir
    api -.->|signing keys| idp
    api -.->|chat, query embedding| ollama
    api -.->|OTLP| collector
    worker -.->|issue embedding| ollama
    worker -.->|OTLP| collector
    worker -.->|AMQP| rabbit
```

Mimir and RabbitMQ are part of Nexus. The other systems are external.

In Kubernetes an Ingress sits in front of web and api. The NetworkPolicy lets only the Ingress
controller and the web pods reach the api.

The api and the worker **never call each other**. They share work through PostgreSQL (the
outbox) and realtime messages through Redis.

## Why each arrow exists

| From -> to | What for | Where in the code | ADR |
|---|---|---|---|
| browser -> web | Pages, Server Actions, and one SSE stream per open project | `apps/web/server.mjs`, `events/projects/[id]/route.ts` | 057, 058 |
| web -> api | REST through the generated client, and one STOMP session per browser stream. The address comes from `NEXUS_API_URL` only | `apps/web/src/server/config.ts`, `realtime.ts` | 057, 058 |
| api -> PostgreSQL | Every request. Each event is written to the outbox in the same transaction | `shared.infrastructure.outbox` | 025 |
| worker -> PostgreSQL | Claims outbox events (`SKIP LOCKED`), runs the consumers, and claims issues to index | `OutboxRelay`, `IssueIndexer` | 025, 054 |
| api -> Redis | Rate limits (own 250 ms connection). Subscribes to realtime messages. Publishes and receives cache invalidations | `RateLimitRedis`, `RedisFanoutConfig`, `RedisCacheInvalidationBus` | 032, 033, 036, 066 |
| worker -> Redis | Publishes realtime messages for the api instances to deliver. Publishes and receives cache invalidations | `StompRealtimePublisher`, `RedisCacheInvalidationBus` | 032, 033, 066 |
| worker -> RabbitMQ | The relay publishes. Subscriptions consume, with retry queues and a DLQ | `MessagingConfig`, `SubscriptionListener` | 027, 066 |
| api -> SMTP | Account e-mails. They never go through the outbox, because they carry a one-time secret | `TransactionalMailer`, called by the identity services | 019 |
| api -> Mimir | Writes samples after commit, and reads history for the assistant | `MetricHistoryWriter`, `IncidentDigest` | 052 |
| api -> OIDC provider | Fetches the signing keys. Nexus never sends it a user's token | `JwksKeyLocator` | 021 |
| api -> Ollama | Assistant answers, and the embedding of each search query | `AssistantService`, `IssueRetrieval` | 049, 050, 054 |
| worker -> Ollama | Embeds issue text, never inside a transaction | `IssueIndexer` | 054 |
| api, worker -> collector | Traces, metrics and logs, only with the `otel` Spring profile | `application-otel.yml` | 045 |
| Alertmanager -> api | Platform alerts open incidents in the operations project | `POST /integrations/alertmanager` | 047 |

## What runs where

"Optional" means the component exists there but is off until configured. "No" means the files in
this repository do not provide it.

| | Local (one process) | Compose, `app` profile | Kubernetes manifests |
|---|---|---|---|
| Processes | One api + worker, web run by hand | api and worker. Web is **not** in compose | api x2+, worker x1, web x2+ |
| PostgreSQL | Compose | Compose | Test instance in the kind overlay. Production must supply one |
| Redis | Not required (`fanout: local`) | Required (`fanout: redis`) | Required. Test instance in the kind overlay |
| SMTP | Mailpit | Mailpit | Test sink in the kind overlay. Production must supply one |
| RabbitMQ | Optional | Optional: the container runs, but `NEXUS_MESSAGING_ENABLED` defaults to `false` | No |
| OIDC | Optional (Keycloak) | On, with Keycloak | No |
| Mimir | Optional | Optional | No |
| Ollama | Optional, runs outside compose | No: the compose file does not pass the AI settings | No |
| Observability stack | Optional | Optional | No |

## What to know when something fails

- **RabbitMQ off is a supported mode, not an outage.** The relay then delivers every event to the
  consumers inside the worker process. With messaging on, the notification and deployment
  consumers move to RabbitMQ subscriptions. A consumer is local or remote, never both.
- **Redis is not a source of truth.** When it is down, rate limits apply per instance and
  realtime messages are dropped. Neither the liveness nor the readiness probe checks Redis or
  RabbitMQ.
- **PostgreSQL is the one hard dependency.** Readiness checks it. Liveness never does (ADR-062).
- **A stopped worker does not stop the api.** Writes are still accepted and events wait in the
  outbox. `nexus.outbox.lag` is published by the api too, so `NexusOutboxLagging` still works. It
  needs the observability stack, so a cluster without one **has no such alert**.

The measured behaviour of these failures is in [docs/chaos/](../chaos/).

## Related

- [ADR-030](../adr/ADR-030-runtime-roles.md): runtime roles
- [ADR-062](../adr/ADR-062-kubernetes.md): Kubernetes
- [Definition of done](definition-of-done.md)
