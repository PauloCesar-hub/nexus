# Exercise: the worker died and nobody noticed

**A chaos lab exercise, not a production incident.**

| | |
|---|---|
| **Date** | 2026-11-27 |
| **Experiment** | `worker-kill`: the only worker killed, then started again after 60 s |
| **Finding** | F5 |
| **Data lost** | None |
| **Source** | [Before](../chaos/2026-11-27-chaos.md), [after](../chaos/2026-11-27-resilience.md) |

## Summary

With the worker dead, the API kept working and **nothing reported a problem**. No alert or log
showed it, and the api pods stayed ready. Meanwhile, 1,563 events were waiting for delivery.

## Impact

- **Requests:** no effect. None failed, and the p99 stayed at about 11 ms.
- **Events:** notifications and automations ran up to about 100 s late. The backlog cleared about
  40 s after the worker came back. **If the worker had stayed down, the delay would have kept
  growing.**

## Timeline (seconds from the start of the fault)

| Time | What happened |
|---|---|
| 0 | The worker is killed. Events build up in the outbox |
| 0 to 60 | Before the fix, **nothing reports a problem** |
| 60 | The worker starts again |
| about 100 | The backlog is back to normal |

## Detection

**None.** In production, the first sign would have been a user asking why a notification had not
arrived.

## Root cause

- **No metric showed how long events had been waiting,** so no alert could use it.
- **Checking the worker alone is not enough.** A dead process cannot report its own failure, and
  a running one can still be stuck.
- **The api is meant to work without the worker.** That protects users, but it also hides the
  failure.

**Underneath all three:** we monitored whether processes were healthy, not whether the work was
getting done.

## What went well

- **The outbox kept every event**, and delivery resumed without anyone's help.
- **Users' requests were not affected:** the api and the worker never call each other.

## Actions

| Action | Status |
|---|---|
| Measure the age of the oldest waiting event (`nexus.outbox.lag`) **on every instance**, the api included | **Done** (ADR-066) |
| Alert when it stays above 60 s for 2 minutes (`NexusOutboxLagging`) | **Done** (ADR-066). It went **pending at 69.5 / 72.7 s** in the two runs after the fix. **It has not been seen firing:** the fault lasts only 60 s. We expect it to fire about 3 minutes after a worker dies for good |
| Cover events that died | **Done** (14.4): dead events do not count as waiting, so this alert cannot see them. `nexus.outbox.dead` and `NexusOutboxDeadEvents` can |
| Write down what to do | **Done** (14.4): [NexusOutboxLagging](../operations/runbooks.md#nexusoutboxlagging) |
| Run these alerts in Kubernetes | **Open.** The manifests do not deploy or configure monitoring, so **neither outbox alert works there**. To be decided with ROADMAP 12.4 |
