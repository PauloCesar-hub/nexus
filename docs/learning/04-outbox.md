# 04 - Transactional outbox

## 1. The wrong listener can undo a user's change

**What happened.** We tried two simple listeners that failed on purpose:

| Listener | The user sees | The user's change |
|---|---|---|
| `@EventListener` | 500 | **Undone** |
| After commit | 201 | Saved, but the listener's work is **lost** |

**Why.** A plain listener runs inside the transaction, so its failure can undo everything. An
after-commit listener runs when it is too late to undo the change, and nothing retries it.

**The rule.** Save the event in the **same transaction** as the change. A separate process then
delivers it, with retries. The event exists only if the change was saved.

**Source:** [ADR-008](../adr/ADR-008-domain-event-listeners-after-commit.md),
[ADR-025](../adr/ADR-025-transactional-outbox.md), `PlainListenerHazardIntegrationTest` and
`OutboxIntegrationTest#aRolledBackChangeLeavesNoEvent`.

## 2. An after-commit listener can lose writes without an error

If it calls a normal `@Transactional` service, that service joins a transaction that has **already
been committed**. Its writes are discarded, and there is no error.

**The rule.** An after-commit listener that writes must start a new transaction (`REQUIRES_NEW`).
Reactions in other contexts use the outbox instead.

**Source:** [ADR-008](../adr/ADR-008-domain-event-listeners-after-commit.md).

## 3. Several relays can share the work

Each relay claims an event with `FOR UPDATE SKIP LOCKED`, so the others skip it. The claim is a
**lease**: if a relay crashes, the event becomes available again. A relay that returns after its
lease has expired cannot overwrite a newer attempt, because each result must match the current
attempt number.

**The rule.** A lock or lease only limits **when** work happens. Check that it is still yours
before saving the result.

**Source:** [ADR-025](../adr/ADR-025-transactional-outbox.md) and
`OutboxIntegrationTest#twoRelaysDrainingTogetherDeliverEveryEventExactlyOnce`.

## 4. Saved events outlive the code that wrote them

- **Event names** use the class's simple name, not its package. The classes had just moved to new
  packages, and waiting events still had to be readable. Startup fails if two events have the
  same simple name.
- **Rolling back can make events unreadable.** If the older version does not know a newer event,
  it marks that event as dead **on its first attempt**. We saw this in the end-to-end test.

**The rule.** An event's name and format are a contract between versions, like a database column.

**Source:** [ADR-025](../adr/ADR-025-transactional-outbox.md) and
[NexusOutboxDeadEvents](../operations/runbooks.md#nexusoutboxdeadevents).

## 5. A metric can improve because something went wrong

**What happened.** After the chaos lab, we added an alert for events that had waited too long.
Later, while writing the runbooks, we noticed a gap: **when an event dies, it stops waiting, so
this metric improves.** No other alert kept reporting it. The DLQ alert only checks RabbitMQ, which
is off by default. An unreadable event does not even count as a failed delivery.

**The rule.** For each metric, ask: **"What failure would make this look better?"** Dead events now
have their own count and alert. In an end-to-end test, the alert fired 89 s after the events died,
with metrics collected every 5 s.

**Writing the runbook revealed the problem.** "What should I do about dead events?" led to "How
would I know there are any?"

**Source:** the [ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) amendment and
`OutboxLagMetricsIntegrationTest#onlyDeadEventsCountAsDeadUntilSomeoneHandlesThem`.

## 6. Background work must stay in the event's tenant

**What happened.** When someone left organization A, the clean-up also checked their work in
organization B. That meant entering a second tenant, which is not allowed. For anyone with work
assigned in both, **the clean-up could never succeed**.

**The rule.** Background work must stay in the event's tenant, even if it seems useful to check
everywhere. The tenant safeguard did its job: it **blocked** the mistake.

**Source:** [ADR-025](../adr/ADR-025-transactional-outbox.md) and
`CrossTenantReconciliationIntegrationTest#leavingOneOrganizationTouchesOnlyThatOrganizationsAssignments`.

## Your turn

1. Why can't Nexus save to PostgreSQL and publish to RabbitMQ without an outbox? Find the point
   where a crash breaks each order.
2. Events may arrive out of order. How does `DeploymentRunner` avoid applying an old event?
3. Choose another Nexus metric. What failure would make it look better?
