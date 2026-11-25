# ADR-027 - RabbitMQ as the event transport, fed by the outbox

**Status:** Accepted
**Date:** 2026-11-24

## Context

ROADMAP 5.2. The outbox (ADR-025) guarantees that an event exists if and only
if its change committed, and delivers it to consumers **in this process**.
The next consumers (notifications 5.4, workers 5.5) need a transport that
works across processes. That transport must survive restarts, retry and
isolate failures, and must not let a broker outage break the API. The brief
promises a Kafka comparison; it is in `docs/learning/rabbitmq-vs-kafka.md`.

## Decision

### Broker and client
- **RabbitMQ 4.1.4** (`docker compose`, image pinned, management UI on
  `:15672`).
- **Classic AMQP 0-9-1 client.** In Spring Boot 4 that is
  `spring-boot-starter-rabbitmq` (`spring-rabbit`). The similarly named
  `spring-boot-starter-amqp` is the **AMQP 1.0** client: newer, and it does
  not give the confirm, manual-ack and DLX toolbox used below.

### Publishing (the outbox relay)
- One **topic exchange**, `nexus.events` (durable). The routing key is
  `<context>.<EventType>` (for example `issue.IssueCreated`), so a subscriber
  binds by context (`issue.*`), by event, or to everything (`#`).
- Messages are **persistent**:
  - `message-id` = the outbox eventId, which consumers deduplicate on (5.3);
  - `type` = the logical event name;
  - tenant and caller travel as headers;
  - the body is the JSON payload.
- **Publisher confirms.** The relay publishes **inside** the outbox delivery
  transaction, after the local consumers, and waits for the broker's confirm
  (`waitForConfirmsOrDie`, 5 s) before marking the row published.
  - **No confirm:** the row is not published and the local consumers' work
    rolls back. They are idempotent and run again.
  - **Confirm received but the commit lost:** the message is a duplicate on
    the broker, never a loss.
- **A broker outage delays events and never kills them.** Any failure to
  confirm is a `BrokerUnavailableException`. The relay gives back the
  attempt it counted at claim time (ADR-025 amendment) and retries every
  15 s, never declaring the event dead for it. Otherwise a 25-minute outage
  would have killed healthy events after 10 attempts.
- **Bounded waits.** A *frozen* broker still accepts TCP connections. Without
  limits, the client waited **up to 10 minutes** for an RPC answer (the
  amqp-client default) and the relay hung. This was found by a test that
  pauses the broker container. Now:
  - `channel-rpc-timeout` is 5 s;
  - `requested-heartbeat` is 10 s;
  - `connection-timeout` is 5 s.
- **Health.** The Rabbit health indicator is **disabled**. While the outbox
  buffers, a broker outage must not turn `/actuator/health` DOWN and get
  instances pulled (ADR-006). Readiness remains `readinessState` + `db`.
  Broker health belongs to monitoring (Phase 9: outbox backlog, dead
  letters).

### Subscribing
- A remote consumer is declared as an `EventSubscription` bean: queue,
  binding keys, consumer, `maxAttempts`, `retryDelay`. `MessagingConfig`
  declares three durable queues for it, plus the bindings and a
  **manual-ack** listener container:
  - `Q`: bound to the exchange;
  - `Q.retry`: TTL = `retryDelay`, which dead-letters back to `Q` through
    the default exchange;
  - `Q.dlq`.
- **Success.** The consumer runs in a database transaction with the
  publisher's tenant and caller replayed (ADR-022). The listener acks after
  the commit.
- **Failure.** The message is re-published to `Q.retry` with
  `x-nexus-attempt + 1`, then acked. After `maxAttempts` it goes to `Q.dlq`
  instead, with `x-nexus-failure` set to the exception class.
- **Poison** (unknown type, unreadable body) goes straight to `Q.dlq`.
- **Forwarding guarantee.** Retry and DLQ publishing uses mandatory routing
  and broker confirms on a separate channel. The original is acknowledged
  after confirmation and successful routing. A failed forward leaves the
  original eligible for redelivery.
- **At least once.** A crash between the re-publish and the ack redelivers
  the original. Consumers deduplicate on `message-id` (5.3).
- **Local or remote, never both.** A consumer referenced by an
  `EventSubscription` is excluded from the outbox relay's local dispatch.
  Without that, it ran twice, and a remote consumer's failure blocked the
  outbox row, so the event never reached the broker. A test caught it.
- **Retry delay is fixed** (not exponential) on purpose. A queue-level TTL
  has no head-of-line problem. Per-message TTLs only expire at the head of
  the queue, so a long delay would block shorter ones behind it.

### Configuration
- `nexus.messaging.enabled=true` enables the broker. The relay delivers
  locally by default. Set `NEXUS_MESSAGING_ENABLED=true` in the shell or
  `.env` to enable it for both application containers in Compose.
- Credentials and host come from `NEXUS_RABBIT_*`; the `docker` profile uses
  the compose service.
- Integration tests run with messaging off. `MessagingIntegrationTest`
  starts a RabbitMQ Testcontainer and switches it on.

## Consequences
- Events now leave the process; deduplication by `message-id` becomes
  mandatory for remote consumers (5.3).
- A dead-lettered message needs a human. Inspection and re-drive tooling
  belongs to Phase 9 operations.
- With several API instances, each one runs the relay, which is safe
  (`SKIP LOCKED`), and each one runs every subscription's listener. RabbitMQ
  distributes a queue's messages across them (competing consumers). Splitting
  consumers into their own deployable is 5.5.

## Verification
`MessagingIntegrationTest` (6 tests, real RabbitMQ through Testcontainers):
- the relay publishes a persistent, confirmed message with id, type, routing
  key, tenant and caller;
- a subscriber gets the event **once**, with the tenant replayed;
- a consumer failing twice succeeds on the third delivery through the retry
  queue, and the DLQ stays empty;
- a consumer that always fails ends in the DLQ with attempt and failure
  headers;
- an unreadable message goes straight to the DLQ as poison;
- **broker paused:** the event is not published, not dead, and its attempt
  is given back; `/actuator/health` stays 200; once the broker returns, the
  event is published and consumed.

Mutation testing killed 6 of 6 mutants:
- an outage treated as an ordinary failure;
- no wait for the confirm;
- a consumer run both locally and remotely;
- no retry;
- poison retried;
- no tenant replay in the subscriber.
