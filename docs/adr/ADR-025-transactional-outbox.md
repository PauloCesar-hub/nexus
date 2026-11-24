# ADR-025 - Transactional outbox with a polling relay

**Status:** Accepted (amends ADR-008: cross-context reactions now go through the outbox)
**Date:** 2026-11-24

## Context

ROADMAP 5.1. Until now, contexts reacted to each other's events with
in-process `AFTER_COMMIT` listeners: `AssigneeReconciliation` and
`OrganizationDepartureListener`. Those reactions are lost if the process dies
between the commit and the listener, or if the listener fails. Both classes
said so in their Javadoc: "full guarantee with the Phase 5 outbox". A message
broker (5.2) has the same problem one level up: "commit, then publish" can
lose the publish. The standard answer is the **transactional outbox**.

## Decision

### Writing
- Every integration event implements `shared.application.event.IntegrationEvent`.
  `AuditCoverageArchitectureTest` enforces that for every record in
  `*.application.event`.
- `OutboxWriter`, a `BEFORE_COMMIT` listener and the second sanctioned
  exception in `EventListenerRules`, inserts each event into `outbox_events`
  **in the publishing transaction**.
  - The event exists **if and only if** the change committed.
  - Services keep calling `ApplicationEventPublisher`; nothing changed for
    them.
- **Stored columns:**
  - the JSON payload;
  - a logical type, the class's **simple name**. It is never the package path,
    because the events had just moved packages and rows in flight must
    survive refactors. `IntegrationEventTypes` scans the classpath and fails
    startup if two events share a simple name;
  - `occurred_at`;
  - the request's **tenant and caller**.
- The row id is the **eventId** consumers deduplicate on (5.3).

### Relaying
`OutboxRelay` is `@Scheduled`, polls every 500 ms, and is switched with
`nexus.outbox.relay.enabled`.
- **One transaction per event.**
  1. Claim the oldest due row with `FOR UPDATE SKIP LOCKED`, so several
     instances never block each other or take the same row.
  2. Run every `IntegrationEventConsumer` of its type **inside** that
     transaction.
  3. Mark the row published.
  - For effects in this database, a successful delivery and its effects
    commit together, so they happen once.
  - A consumer failure rolls all of it back.
- **Retry.** After a failure, a new transaction sets `attempts + 1`,
  `last_error` (the exception **class** only; messages may contain data) and
  `available_at = now + 2^(attempts-1) s`, capped at 5 minutes.
- **Dead rows.** After 10 attempts the row is **dead**: kept, logged at ERROR,
  never retried automatically. This is the outbox's dead-letter state. A
  payload that cannot be read (unknown type, broken JSON) is dead at once:
  the **poison** case.
- **Context replay.** The original tenant and caller are set while consumers
  run and **until after the commit**. A consumer's own access checks and the
  `BEFORE_COMMIT` writers (audit, outbox) of events it publishes then behave
  as in the request.
  - A first version cleared the context before the commit. The audit of
    `ISSUE_UNASSIGNED_ON_ACCESS_LOSS` then failed for lack of a tenant; a
    test caught it.
- **Ordering.** There is **no ordering guarantee** across events: parallel
  instances claim different rows, and retries reorder. Consumers must be
  idempotent and decide from **current state**, or from the event's own
  timestamp.
- **Retention.** Published rows are purged after 7 days. Dead rows are kept.

### Consumers moved to the outbox
- `AssigneeReconciliation` and `OrganizationDepartureListener` no longer use
  `AFTER_COMMIT` + `REQUIRES_NEW`. They are `IntegrationEventConsumer`s, so
  their effects are now guaranteed: retried until they succeed.
- **Bug found and fixed (cross-tenant).**
  - Leaving organization A made `AssigneeReconciliation` re-check the
    person's assignments in **every** organization.
  - With assignments in A and B, the access check for B entered a second
    tenant, which ADR-022 forbids, so the cleanup could never succeed.
  - It now stays inside A (`ProjectAccessService.isInOrganization`).
  - Regression test: `CrossTenantReconciliationIntegrationTest`.
- **Late delivery made real.** The departure cleanup now deletes only the
  project memberships created **at or before the departure**.
  - If the person re-joins and is added to a project before the cleanup
    arrives, that new membership is kept.
  - Known window, normally under a second: between a departure and its
    cleanup, the old memberships still exist. They grant nothing while the
    person is outside the organization. If the person re-joins inside the
    window, the old memberships are removed when the cleanup arrives.

### What stays in the request transaction
The audit trail (ADR-024) still records `BEFORE_COMMIT`. It must commit with
the action, and it is not a cross-context reaction that can fail
independently.

## Consequences
- **Cost.** One extra INSERT per integration event in the business
  transaction (on top of the audit row). Then the relay does one small
  transaction per event.
- **Tests.** Integration tests run with the relay **disabled**
  (`src/test/resources/application.properties`) and call
  `OutboxRelay.drainAll()` where they expect a reaction, which makes them
  deterministic. `OutboxSchedulerIntegrationTest` proves the scheduler
  delivers on its own when enabled.
- **5.2 (RabbitMQ)** becomes another destination of the same relay. The
  broker publish moves into the relay's transaction scope with publisher
  confirms. The outbox is what makes that publish safe.
- **Operations.** `OutboxRelay.backlog()` gives the pending and dead counts.
  Metrics and an alert on dead rows belong to Phase 9.

## Verification
- `OutboxIntegrationTest` (7 tests) covers:
  - the row is written with the change, carrying tenant and caller;
  - a rolled-back change leaves no row;
  - delivery happens exactly once, with the context replayed and cleared
    afterwards;
  - a failing consumer gets attempts, backoff, "not due yet", then dead,
    never retried;
  - poison goes dead at once;
  - **two relays draining 40 events concurrently deliver each one exactly
    once**;
  - purge keeps dead rows.
- `OutboxSchedulerIntegrationTest`: the real scheduler delivers.
- `CrossTenantReconciliationIntegrationTest` covers the bug above.
- `ProjectVisibilityIntegrationTest` (late delivery) covers two cases: the
  cleanup arrives after a re-join, and a membership granted after the re-join
  is kept.
- Mutation testing killed 9 of 9 mutants:
  - no `SKIP LOCKED`;
  - no backoff;
  - never dead;
  - poison retried;
  - no context replay;
  - purge deleting dead rows;
  - a failed delivery committed;
  - the departure deleting new memberships;
  - reconciliation across organizations.

  The "failed delivery committed" mutant survived at first: the test
  consumer threw before writing anything. It now writes first, and the test
  asserts that the partial effect is rolled back.
