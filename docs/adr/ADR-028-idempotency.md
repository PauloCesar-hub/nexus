# ADR-028 - Idempotency: processed events for consumers, Idempotency-Key for HTTP

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 5.3. Delivery is at least once on every path:
- the outbox relay can redeliver when a lease expires (ADR-025);
- the broker redelivers when a process crashes between work and ack;
- confirmed messages can be duplicated when the outbox commit is lost
  (ADR-027).

Clients have the mirror problem. A timeout on `POST /issues` cannot tell "not
created" from "created, answer lost", and a blind retry creates two issues.

## Decision

### 1. Consumers: `processed_events` (V20)
- The relay and the broker listeners never call a consumer directly. They
  call `ProcessedEvents.consumeOnce(consumer, event, eventId)`.
  1. `INSERT (consumer, event_id) ON CONFLICT DO NOTHING`, **in the same
     transaction as the consumer's writes** (`Propagation.MANDATORY`).
  2. If the row already existed, the duplicate is skipped and logged.
  3. Otherwise the consumer runs.
  - The record and the effect commit together or not at all. A failed
    attempt leaves no record, so its retry runs for real.
- **Effects in this database therefore happen exactly once,** however many
  times the event arrives. Effects outside the database, such as e-mail or
  webhooks, still need their own guard; that comes with 5.4.
- The key is per consumer (`consumerName()`, the simple class name by
  default; renaming it is like renaming a table), so two consumers of one
  event do not hide each other.
- Retention is 30 days, well past any redelivery window. The purge runs with
  the outbox cleanup.

### 2. HTTP: `Idempotency-Key` (V20 `idempotency_keys`, `IdempotencyKeyFilter`)
- **Scope.** The header applies to **authenticated POST, PUT, PATCH and
  DELETE**. It is ignored on reads.
  - It is also ignored, deliberately, on **public routes**: replaying a
    stored `/auth/login` or `/auth/refresh` response would hand its tokens
    to whoever repeats the call.
  - Keys are **per user**: the same key sent by two users is two
    independent keys.
- **Protocol** (Stripe-style):
  - **New key:** reserved `IN_PROGRESS` with `request_hash` = SHA-256 of
    method, path, query and body. A PostgreSQL transaction-scoped advisory
    lock serializes requests for this user and key. The reservation, business
    writes and the response (status, content type,
    body up to 1 MB) commit together before the response is sent. Completed
    responses are kept for **24 hours**. A handled 4xx can also be stored
    after the business transaction rolls back, if a concurrent retry has not
    already taken ownership.
  - **5xx or exception:** business writes roll back and the reservation is
    released for retry.
  - **Same key, same request:** the stored response is replayed **without
    running anything**, with `Idempotent-Replayed: true`.
  - **Same key, different request:** 422 `idempotency_key_reused`.
  - **Same key while the first request is still running:** 409
    `idempotency_request_in_progress` with `Retry-After: 1`.
  - **Invalid key** (not 1-255 visible ASCII characters): 400
    `invalid_idempotency_key`.
- **Filter order is now explicit.** `JwtAuthenticationFilter` is `+10` and
  `IdempotencyKeyFilter` is `+20`. The idempotency filter needs the
  principal, and must run inside the authentication filter's cleanup scope.

## Known limits
- **Interrupted transactions.** PostgreSQL releases the advisory lock and
  rolls back the reservation and the business write together. A retry can
  proceed as soon as the database accepts requests again. A successful commit
  stores the response together with the write, so a lost HTTP response can be
  replayed. The five-minute lease applies to legacy reservations persisted by
  older replicas during upgrade.
- **The stored responses hold the data that was returned** (for example a
  created issue) for 24 hours, in the same database and under the same user
  scope.

## Verification
- `IdempotencyKeyIntegrationTest` (real HTTP):
  - the same key and request replay a byte-identical response and create one
    issue;
  - a key reused for a different request gets 422;
  - without a key, every request runs;
  - keys are per user;
  - a 5xx releases the key, and the retry creates the issue;
  - 4xx responses are remembered and replayed;
  - **6 concurrent requests with one key create one issue**, and the others
    get 201 (replay) or 409;
  - an invalid key gets 400;
  - login ignores the header and never stores a response.
- **Deliberate duplicates** (the ROADMAP's requirement):
  - `OutboxIntegrationTest`: the same outbox row is delivered twice; the
    consumer runs once, the row completes, and there is one
    `processed_events` row;
  - `MessagingIntegrationTest`: the **same message is published twice** to
    RabbitMQ and the effect happens once.
- Mutation testing killed 5 of 5 mutants:
  - no event deduplication;
  - a reused key not compared;
  - a 5xx response stored;
  - the header honoured on public routes;
  - a reservation that always steals the key.
