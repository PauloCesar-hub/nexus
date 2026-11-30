# 05 - Idempotency

## 1. Duplicates are normal

An event can arrive twice even when every part works as designed:
- **An outbox lease expires** while the event is still being processed.
- **A process crashes** after finishing the work but before acknowledging the message.
- **RabbitMQ confirms a message,** but the relay's database transaction fails.

A user may also repeat a request when the response is lost. **The sender cannot tell whether a
missing response means the work was not done.**

**Source:** [ADR-028](../adr/ADR-028-idempotency.md) and
[ADR-027](../adr/ADR-027-rabbitmq-transport.md).

## 2. Save the record and the work together

| When the record is saved | What a crash can cause |
|---|---|
| Before the work, in another transaction | The work is **lost**: the retry thinks it is done |
| After the work, in another transaction | The work happens **twice** |
| **In the same transaction** | Both are saved, or neither is |

**The rule.** `ProcessedEvents.consumeOnce` inserts (consumer, event id) with
`ON CONFLICT DO NOTHING` in the consumer's transaction. It requires an existing transaction
(`MANDATORY`), so it cannot accidentally use a separate one.

**Each consumer has its own record.** Otherwise, one consumer could make another skip an event.
That also makes the consumer's name part of the stored data: renaming it is like renaming a table.

**This only covers work in the same database.** It cannot undo an e-mail or a call to another
service. Those need their own protection.

**Source:** [ADR-028](../adr/ADR-028-idempotency.md) and
`OutboxIntegrationTest#aRedeliveredEventIsSkippedByConsumersThatAlreadyProcessedIt`.

## 3. The record has an expiry date

Consumers remember events for 30 days. Normal retries finish well within that time, but **a person
might replay an older event**. A consumer that had already handled it could then run it again.

**The rule.** A protection that expires also limits manual actions, so the replay runbook includes
this limit. Our replay test did **not** show that completed work is skipped: no consumer had
recorded its event. Other tests cover that.

**Source:** [NexusOutboxDeadEvents](../operations/runbooks.md#nexusoutboxdeadevents).

## 4. Choosing which responses to replay is a security decision

With an `Idempotency-Key`, Nexus can save a response and return it when the request is repeated:

| Case | What Nexus does | Why |
|---|---|---|
| Login or session refresh | Ignores the key | A saved response would give its tokens to whoever repeated the request |
| Two users with the same key | Keeps their keys separate | Nobody can see another user's response |
| The same key with a different request | 422 | Returning the first response would hide a client bug |
| 5xx or 429 | Does not save the response | The problem is temporary |

**The 429 rule came from writing its test.** Before it, one temporary "too many requests" response
**would have been returned for every retry over the next 24 hours**.

**Source:** [ADR-028](../adr/ADR-028-idempotency.md),
[ADR-036](../adr/ADR-036-distributed-rate-limits.md),
`IdempotencyKeyIntegrationTest#keysArePerUserSoNobodyReplaysSomeoneElsesResponse` and
`ApiRateLimitIntegrationTest#aTenant429InsideAnIdempotentWriteCommitsNothingAndIsNotReplayed`.

## 5. Sometimes the current state is enough

Some operations do not need a separate record:
- **Deployments** move to the next step only if they are still in the status named by the event.
  A repeated or old event does nothing.
- **Adding a label** uses `ON CONFLICT DO NOTHING`.
- **Automations** save a claim for each automation and event before acting.

**The rule.** First try to make repeating the operation harmless. Add a separate record when the
current state cannot show whether the work was done.

**Source:** [ADR-039](../adr/ADR-039-deployment-engine.md),
[ADR-016](../adr/ADR-016-comments-and-labels.md),
[ADR-042](../adr/ADR-042-automations.md) and
`DeploymentRunnerTest#aStaleOrDuplicateEventDoesNothing`.

## Your turn

1. Add a consumer that sends an e-mail. Where can a crash cause two e-mails, or none? Which would
   you choose?
2. Why does the key use a hash of the **whole** request, not only its body?
3. `consumeOnce` gives "exactly once" effects in the database. Why is delivery still not exactly
   once?
