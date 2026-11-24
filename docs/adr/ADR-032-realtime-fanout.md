# ADR-032 - Realtime fan-out across instances with Redis Pub/Sub

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 6.2. The STOMP gateway (ADR-031) uses an in-memory broker, so it only
reaches the sockets of the process that produced the event. Two setups break
it:
- **split roles** (ADR-030): events are processed on a worker, which has no
  sockets;
- **several API instances**: a client on instance 2 misses events produced on
  instance 1.

The ROADMAP asks to prove that a client on one instance receives an event
from another.

## Decision
- **Redis Pub/Sub**, channel `nexus:realtime`.
  - After commit, the producing process (api or worker) PUBLISHes a
    `RealtimeEnvelope` with its kind (`PROJECT` or `USER`), target id and
    ids-only payload.
  - **Every instance with the `api` role subscribes** and hands the envelope
    to **its own** STOMP broker.
  - The per-message access and expiry checks (ADR-031) run on the delivering
    instance, for its own sessions.
  - Worker-only instances publish but do not subscribe, since they have no
    sockets.
- **Why Pub/Sub and not RabbitMQ.**
  - This traffic is ephemeral and fire-and-forget: a message missed while a
    client was offline is not replayed.
  - Pub/Sub broadcasts to every current subscriber without declaring queues
    per instance.
  - The durable, at-least-once path stays outbox → RabbitMQ (ADR-025/027).
  - **The database stays the truth**: notifications are persisted, and
    clients refetch on reconnect.
- **Configuration.** `nexus.realtime.fanout` is `local` or `redis`.
  - `local` is the default for a plain `spring-boot:run`, which needs no
    Redis.
  - The `docker` profile sets `redis`.
  - **Any deployment with more than one process needs `redis`.** An instance
    with split roles and `local` fan-out logs a WARN at startup.
  - An unknown value refuses to start.
- **Best effort.** A failed PUBLISH is logged and never thrown, because the
  business transaction already committed. An unreadable envelope is dropped
  with a WARN.
- **Redis returns under ADR-006.** It entered with its first code path and
  its tests. `management.health.redis.enabled=false` keeps it out of
  `/actuator/health`: realtime is never a reason to pull an instance.

- **Architecture rule R4 amended** (`LayeringArchitectureTest`, CLAUDE.md).
  Spring Data stays confined to `infrastructure.persistence`, with one named
  exception: `realtime.infrastructure.messaging` may use Spring Data
  **Redis** as a transport, and never JPA, repositories or domain paging.
  The test caught the dependency before this was made explicit.

## Verification
- `MultiInstanceRealtimeIntegrationTest` runs **two real application
  instances** sharing the Testcontainers Postgres and a Redis container:
  - A is the test context, with roles `api,worker`;
  - B is started by the test, with role `api`.

  A STOMP client connected to **B** receives the `IssueCreated` produced over
  HTTP on **A** and relayed by A's outbox.
- Mutation testing killed 2 of 2 mutants: api instances not subscribing, and
  the publisher always going local. Both cut delivery to B.
- `RealtimeGatewayIntegrationTest` (local fan-out) is unchanged and green.

## Incident during development
The first version of the two-instance test passed B's settings with
`SpringApplicationBuilder.properties(...)`. Those are **default properties,
the lowest precedence**, so `application.yml` won. B started on port 8080
**against the developer's local Postgres from docker compose** and migrated
it from V14 to V21 (the same migrations the app applies on its next start;
V19 deletes orphaned project grants).

Fixes:
- B's settings are passed as command-line arguments, the highest precedence.
- The test now **asserts that B uses the Testcontainers datasource** before
  doing anything else.

Lesson for tests that start extra instances: pass properties as arguments
and assert the datasource.
