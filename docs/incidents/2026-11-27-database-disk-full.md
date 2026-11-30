# Exercise: the database disk filled up

**A chaos lab exercise, not a production incident.**

| | |
|---|---|
| **Date** | 2026-11-27 |
| **Experiment** | `disk-fill`: PostgreSQL's 512 MiB disk filled to 100 % |
| **Fault length** | 60 s |
| **Finding** | F4 |
| **Data lost** | No acknowledged write. **In run 1, 3 notifications were left in the DLQ** |
| **Source** | [Before](../chaos/2026-11-27-chaos.md), [after](../chaos/2026-11-27-resilience.md) |

## Summary

With the disk full, **every write failed** and reads kept working. That is expected. Two things
were not: some failures looked like bugs, and some events gave up before the disk had space again.

## Impact

Both runs, before the fix:
- **Failed requests:** 1,059 in run 1 and 966 in run 2, about 17 % of the traffic.
- **Wrong status:** 325 and 108 of those returned **500**, which looks like a bug, instead of
  **503**, which tells a client to try again later.
- **Notifications:** 3 reached the DLQ in run 1 and none in run 2. They would not be delivered
  unless someone replayed them.

## Timeline (seconds from the start of the fault)

| Time | What happened |
|---|---|
| 0 | The disk fills up. Writes fail with 503 or 500. Reads work |
| during the fault | Failed notifications retry every 10 s. In run 1, 3 use up all their attempts. `NexusEventDeliveryFailures` goes pending |
| 60 s after they reach the DLQ | Run 1: `NexusDeadLetters` fires |
| 60 | Space is available again. Writes succeed within 1 s |

## Detection

- **`NexusDeadLetters` fired in run 1**, after the messages had already given up.
- **Nothing reported the full disk itself.** The lab has no disk metric.

## Root cause

1. **The same failure was reported in two ways.** Spring's JDBC layer recognised a full disk
   (SQLSTATE 53100) as a 503. Through Hibernate, it became a generic 500.
2. **Too few retries:** five attempts, 10 s apart, gave up after about 40 s. The outage lasted 60 s.
3. **Misleading logs:** the outbox relay logged each failed check as an unexpected error, with a
   stack trace.

**Underneath the second one:** the retries were never compared with how long a real outage lasts.

## What went well

- **PostgreSQL stayed up**, and it recovered without a restart.
- **No acknowledged write was lost.**
- **The DLQ kept the three notifications** instead of dropping them.
- **Running the experiment twice mattered.** The DLQ problem appeared in only one of the two runs.

## Actions

| Action | Status |
|---|---|
| Return 503 for every temporary database failure (`DatabaseFailures`) | **Done** (ADR-066). 500 responses after the fix: **0 / 0** |
| Retry with growing, slightly random delays: 8 attempts, up to about 37 minutes of waits | **Done** (ADR-066). Messages in the DLQ after the fix: **0 / 0**. Before, only one of two runs had any, so two clean runs are weak proof on their own. The longer waits are what cover a 60 s outage |
| Log a database outage seen by the relay once | **Done** (ADR-066) |
| Write down and test how to replay a DLQ | **Done** (14.4): [NexusDeadLetters](../operations/runbooks.md#nexusdeadletters). Tested with sample messages, without a running Nexus consumer |
| Alert when events die in the outbox itself | **Done** (14.4): `NexusOutboxDeadEvents`. It fired in an end-to-end test with events made dead on purpose. No chaos experiment has triggered it |
| Alert **before** the database disk is full | **Open.** It needs a disk metric from the platform. To be decided with ROADMAP 12.4 |
| A safe way to close an event that must not be replayed | **Open:** [NexusOutboxDeadEvents](../operations/runbooks.md#nexusoutboxdeadevents). Tracked in ROADMAP 14.4 |

**Still noisy:** during a full disk, the relay logs one WARN for each failed attempt to deliver
an event.
