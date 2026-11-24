# ADR-031 - Realtime gateway: STOMP over WebSocket, authenticated in CONNECT

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 6.1: push issue and project activity to browsers. The gateway must
be authenticated with the token on the handshake, and subscriptions must be
tenant-scoped.

Two constraints matter:
- `CurrentPrincipalHolder` and `TenantContext` are request thread-locals
  (ADR-022), and the WebSocket messages run on broker threads, not request
  threads.
- A WebSocket session outlives the 15-minute access token (ADR-020).

## Decision

### Protocol and endpoint
- **STOMP over WebSocket** at `/ws`, with no SockJS fallback. STOMP gives
  SUBSCRIBE, destinations and ERROR frames for free, and has mature browser
  clients. A raw WebSocket would mean inventing a subscription protocol.
- The **handshake `GET /ws` is public**: `PublicEndpoints` and its pinned
  test were updated. Authentication happens in the **STOMP CONNECT frame**
  through the `Authorization: Bearer <access token>` header, **never in the
  URL**, which ends up in proxy and access logs. The same `TokenValidator`
  as HTTP accepts our HS256 tokens and the external IdP's (ADR-009/021). No
  valid token means an ERROR frame and a closed session.
- **Origin check:** `nexus.realtime.allowed-origins` (default
  `http://localhost:3000`) guards against cross-site WebSocket hijacking.
- Incoming frames are capped at 16 KB.
- **Clients only listen in this version.** SEND is refused.

### Subscriptions (inbound check)
- `/topic/projects/{projectId}` is allowed only if
  `ProjectAccessService.canSee` returns true.
- `/user/queue/notifications` is the user's own queue (Spring user
  destinations).
- **Everything else is refused** (deny by default).

### Delivery (outbound check, on EVERY message)
- **Access is re-checked per message per subscriber.** A user who loses access
  after subscribing (removed, or the project turned private) gets nothing
  more, immediately. Cost: one access lookup per message per subscriber;
  6.4 caches it.
- **The token expiry ends delivery.** After the access token's `exp`
  (read from the verified token), the session receives nothing and every
  inbound frame is refused, so the client reconnects with a fresh token.
  Revocation therefore stays bounded by the 15-minute token lifetime
  (ADR-020).
- **Session registry.** Broker-to-session messages carry the session id but
  **not the user**. `StompSessions` maps session to user (filled on CONNECT,
  removed on disconnect). A test caught this: without it, every message was
  dropped.
- **Thread-locals.** Access checks run on broker threads and enter a tenant
  (ADR-022). `StompAccess` **clears it after every check**; otherwise the
  next message on that pooled thread would run inside it.

### What is pushed
- `ProjectActivityConsumer` (an outbox consumer) announces issue activity on
  the project topic: created, updated, assigned, status, trash/restore,
  comments and labels.
- `NotificationConsumer` pushes each new notification to its recipient's
  queue: `{notificationId, type, issueId, eventId}`.
- Every payload is **ids and enums only**, plus `eventId`. Delivery is at
  least once, so clients drop duplicates by `eventId` and refetch what they
  display.
- Sends happen **after commit** (`RealtimePublisher`, a port in
  `shared.application.realtime`), never for work that rolled back.

### Side fix: the mail executor
- `@EnableWebSocketMessageBroker` registers its own `Executor` beans. Boot
  then **stops creating `applicationTaskExecutor`**, which the after-commit
  mailer (ADR-019) used, and startup failed.
- Mail now has a dedicated, bounded `mailExecutor`: 2-4 threads, a queue of
  500, and caller-runs when full.

## Consequences and limits
- **Single instance only** for now: the in-memory broker only reaches this
  instance's sessions. Two cases do not work yet:
  - With **split roles** (ADR-030), the consumers run on the worker, which
    has no sockets.
  - With **several API instances**, a client on instance 2 misses events
    produced on instance 1.

  **That is exactly ROADMAP 6.2** (cross-instance fan-out). Until then,
  realtime works in the default combined role.
- There are no STOMP heartbeats yet. Idle connections rely on TCP and proxy
  timeouts.

## Verification
- `RealtimeGatewayIntegrationTest` (6 tests, real Tomcat, STOMP client) covers:
  - CONNECT without a token or with a bad token is refused;
  - a visible project's activity arrives with ids only (the title is never in
    it);
  - a private project's topic and an unknown destination are refused, and
    the session is closed;
  - **losing access after subscribing stops the messages**, while the owner
    still receives;
  - notifications reach their recipient only;
  - SEND is refused.
- `StompInterceptorsTest` covers: an expired session receives nothing and
  cannot subscribe; `exp` is read from the token.
- The deny-by-default and public-endpoint pins were updated for `GET /ws`.
- Mutation testing killed 4 of 4 mutants:
  - connecting without a token;
  - subscribing without an access check;
  - no outbound re-check;
  - ignoring expiry.
