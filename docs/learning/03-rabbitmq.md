# 03 - RabbitMQ

For why we chose it, see [RabbitMQ or Kafka](rabbitmq-vs-kafka.md).

## 1. A hung broker is harder to handle than a dead one

**What happened.** A test **paused** the broker instead of stopping it. Its TCP connections stayed
open, and the outbox relay hung. By default, the client can wait **up to 10 minutes** for a
response.

**Why.** A dead broker usually refuses the connection, so the failure is quick. A hung one does
not respond, and the client keeps waiting.

**The rule.** Limit every wait: 5 s to connect, 5 s for a response and a 10 s heartbeat. **Test
every dependency both hung and stopped.**

**Source:** [ADR-027](../adr/ADR-027-rabbitmq-transport.md) and
`MessagingIntegrationTest#aBrokerOutageDelaysEventsNeverKillsThemAndLeavesTheApiHealthy`.

## 2. A broker outage should not use up an event's attempts

**The problem.** An event is dead after 10 failed attempts. If a broker outage counted towards that
limit, **a 25-minute outage would have killed healthy events**.

**The rule.** Separate "this event failed" from "nothing can be delivered right now". A broker
failure gives the attempt back. The event waits and never dies because of the outage.

**Source:** [ADR-027](../adr/ADR-027-rabbitmq-transport.md).

## 3. Retries must last longer than the outage

**What happened.** Subscriptions retried five times, 10 s apart, so they gave up after about 40 s.
In the chaos lab, the database disk was full for 60 s. Three notifications reached the DLQ in
**one of two runs**, depending on timing.

**The rule.** Decide how long an outage the retries must survive, then choose the delays. There
are now 8 attempts with growing delays, up to about 37 minutes in total. **Each wait is shortened
by a random amount, up to 25 %,** so that failed messages do not all return at once.

**Two clean runs after the fix are weak proof,** because one of the two earlier runs was clean too.
The longer waits are the stronger reason to expect the fix to work.

**Source:** [ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md), `EventSubscriptionBackoffTest`
and the [post-mortem](../incidents/2026-11-27-database-disk-full.md).

## 4. Do not change an existing queue's delay

RabbitMQ refuses to declare an existing queue again with different settings, such as a new TTL.
During a deployment, the old and new versions also run together.

**The rule.** Create new queues with the delay in their names (`<queue>.retry.<ms>ms`). Keep the
old queue until no running version uses it. This is the **expand and contract** approach we use
for database changes.

**Source:** [ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) and `EventTopology`.

## 5. Moving a message to a retry queue has a gap too

To retry a message, Nexus copies it to another queue and then acknowledges the original:
- **If it acknowledges first,** a crash loses the message.
- **If it copies first,** a crash leaves two copies.

**The rule.** Copy first, wait for the broker to confirm the copy, then acknowledge the original.
Duplicates can happen, so consumers must handle them ([05](05-idempotency.md)). The copy must also
reach a real queue. Otherwise, the original stays where it is.

**Source:** [ADR-027](../adr/ADR-027-rabbitmq-transport.md) and
`MessagingIntegrationTest#missingRetryQueueRetainsTheOriginalUntilItCanBeForwarded`.

## 6. A message from the DLQ gets only one more attempt

**What happened.** We tested DLQ replay with sample messages. Each one kept its id, which helps
prevent duplicate work. It also kept its **attempt count**, already 9 when the limit is 8. By that
rule, another failure sends it straight back to the DLQ. No Nexus consumer ran in this test.

**The rule.** Fix the cause before replaying messages. Test a runbook's commands before anyone
needs them: the Shovel plugin used for replay is **off** by default in our RabbitMQ image.

**Source:** [NexusDeadLetters](../operations/runbooks.md#nexusdeadletters).

## Your turn

1. Why does the relay publish to RabbitMQ **before** its database transaction commits? What can
   go wrong, and what handles it?
2. Work out the seven retry delays. Do they add up to about 37 minutes?
3. Should a replay reset the attempt count? Give one reason for each answer.
