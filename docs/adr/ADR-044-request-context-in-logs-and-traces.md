# ADR-044 - Request context in logs AND traces, one span per event

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 9.1: every request carries `trace_id`, `span_id`, `tenant_id` and
`user_id`, in the MDC and as trace attributes.

Before this change:
- **The log lines already had all four.** The pattern printed Micrometer's
  `traceId`/`spanId`; `JwtAuthenticationFilter` and `TenantContext` put
  `user_id`/`tenant_id` in the MDC.
- **The spans had neither user nor tenant.** In a tracing backend (Tempo,
  9.2) you could not answer "show me this tenant's slow requests".
- **Event deliveries had no span of their own** (outbox relay, broker
  listener). Everything one poll delivered landed in one trace, or in none.
- **Nothing tested any of it.**

## Decision

- **`RequestContextTags` (in `shared.security`) is the only writer of these
  keys.** Each call sets the MDC entry **and** the current span's attribute:

  | MDC key | Span attribute | Set by |
  |---|---|---|
  | `user_id` | `user.id` (OTel semantic convention) | authentication, and event deliveries for the replayed actor |
  | `tenant_id` | `nexus.tenant_id` | `TenantContext.enter` (only when access is granted, ADR-022) |
  | `event_id` | `nexus.event_id` | event deliveries |

  - **Ids only.** E-mails and names would end up in a tracing backend with
    its own retention and access rules.
  - **Clearing stays where it was**, in each unit of work's `finally`:
    `JwtAuthenticationFilter`, `TenantContext.clear`, and
    `clearUserAndEvent` in the relay and the listener.
- **One observation per delivered event: `EventDeliveryObservation`**
  (`nexus.event.delivery`), used by `OutboxRelay` (`transport=outbox`) and
  `SubscriptionListener` (`transport=broker`).
  - Each event is its own span, tagged with its tenant, actor and id: the
    replayed context is set inside it.
  - It is also a **timer**, `nexus.event.delivery{event.type, transport, error}`,
    the per-event-type latency and failure rate 9.3 and 9.5 need. The event
    id is a span attribute only; it is never a metric tag, because its
    cardinality is unbounded.
  - Continuing the **request's** trace into the delivery (a traceparent stored
    in the outbox row) is 9.2. For now a delivery starts a new trace.
- **Error responses do not get a trace-id header.** Tenant-isolation tests
  require a foreign resource's 404 to be byte-identical to a nonexistent one,
  headers included. A per-request id there would break that guarantee for
  nothing. Operators correlate by time, user and tenant in the logs.

## Verification

`RequestContextObservabilityIntegrationTest` captures real log events
(Logback) and real exported spans (a `SpanExporter` bean). It checks that:
- the probe request's log line has `traceId` (equal to the request's trace),
  `spanId`, `user_id` and `tenant_id`;
- its server span has `user.id` and `nexus.tenant_id`;
- nothing is left in the MDC afterwards;
- two `IssueCreated` deliveries produce two `nexus.event.delivery` spans, in
  **two different traces**, each with its event id, user, tenant and type,
  plus the timer.

Mutation testing, 5/5 killed:
- MDC without span attributes;
- no span per delivery;
- `event_id` leaking;
- tenant only in the MDC;
- user only in the MDC.

**Not covered by a test:** the broker path (`SubscriptionListener`) uses the
same helper and observation, but this test runs the outbox path only.

## Consequences
- Any new unit of work that runs outside a request (a scheduled job, a new
  listener) must use `RequestContextTags` and clear it in a `finally`.
- 9.2 adds the collector, Tempo and Loki, plus trace propagation through the
  outbox and RabbitMQ.
