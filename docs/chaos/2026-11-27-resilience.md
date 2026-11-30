# Resilience fixes, before/after (ROADMAP 13.4)

**Date:** 2026-11-27
**Method:** ADR-065, `tests/chaos/`. Fixes: ADR-066.

| | Before (13.3) | After (13.4) |
|---|---|---|
| Revision | `3cfab22` | `09ddde5` + the 13.4 changes (this PR) |
| Image | `sha256:35aed2b36b8d` | `sha256:6e92824b061a` |
| Runs | 2 ([chaos report](2026-11-27-chaos.md)) | 2 |

## Environment

The environment is the one in the [13.3 report](2026-11-27-chaos.md#environment). A comparison
of the four runs' environment blocks found two differences:
- **the image** (name and id);
- **`ingress_connect_timeout_s`:** 1 after. The field did not exist before: the lab's nginx
  configuration had a fixed 5 s.

The lab now reads the ingress connect timeout from `infrastructure/kubernetes/base/ingress.yaml`,
so the change is part of the fix under test (F3).

The rest of the setup:
- the same cpusets and the same limits: 2 api pods, 2 CPU and 1 GiB each;
- 40 VUs, about 98 RPS, 80 % reads;
- 60 s faults, then 120 s of observation;
- Postgres on 512 MiB;
- the same pinned image digests.

**Numbers.** Unless stated otherwise, each figure is run 2 of 13.3 against both runs of 13.4,
as `run 1 / run 2`. Run 1 of 13.3 is quoted where it differs.

## Summary

| Finding | Experiment | Before | After | Fixed? |
|---|---|---|---|---|
| F1 | redis-kill: p99 | 2,005 ms | 96 / 8 ms | yes |
| F1 | redis-blackhole: p99 | 2,008 ms | 254 / 254 ms | yes |
| F2 | redis-kill: outbox backlog peak (steady about 10) | 1,089 | 15 / 13 | yes |
| F2 | redis-blackhole: outbox backlog peak (steady about 10) | 1,940 | 14 / 11 | yes |
| F2 | redis-blackhole: drained after removal | 65.3 s | 1.4 / 1.4 s | yes |
| F3 | api-kill: p99 | 5,006 ms | 1,006 / 1,008 ms | yes |
| F3 | api-kill: degraded seconds | 10 s near zero (0-16 RPS) | 7 / 10 s at about 45 RPS | partly, see F3 |
| F4 | disk-fill: 500 responses | 108 (run 1: 325) | **0 / 0** | yes |
| F4 | disk-fill: dead letters | 0 (run 1: 3) | 0 / 0 | yes |
| F5 | worker-kill: alert | none | `NexusOutboxLagging` pending at 69.5 / 72.7 s | yes |
| F6 | rabbitmq-kill: WARN/ERROR lines | 3,187 | 30 / 30 | yes |

**Integrity.** None of the 36 experiments across the four runs lost an acknowledged write.
The outbox ended with nothing pending every time.

## F1 + F2: Redis dead or hung

**Before.**
- **The api answered nothing for about 4 s** (p99 2 s). Every request waited for the shared 2 s
  timeout twice: once for the user limit, once for the tenant limit.
- **Event delivery stalled behind the realtime publish:** the backlog peaked at 1,940.

**After.**

| | redis-kill | redis-blackhole |
|---|---|---|
| Failed requests | 0 / 0 | 0 / 0 |
| p99 | 96 / 8 ms | 254 / 254 ms |
| Backlog peak | 15 / 13 | 14 / 11 |

- **The blackhole p99 is the 250 ms limiter timeout.** A request that reaches the limiter while
  the breaker is closed pays it once. Then the breaker opens for 5 s and the limit is per
  instance, as ADR-036 intends.
- **A dead Redis costs almost nothing.** `REJECT_COMMANDS` fails at once while the connection is
  down.
- **The realtime publisher logged its outage twice per run**, once per fault:
  - "unavailable ... logged once" at the start of each fault;
  - then "available again after 60 s (12 operations affected)" or "after 103-108 s
    (20-21 operations affected)".
- **Pushes during the outage were dropped and counted** in `nexus.pubsub.dropped`. That is
  correct for a best-effort channel: ADR-031 makes the database the truth.

**Left as is.** Lettuce's own `ConnectionWatchdog` still logs one WARN per reconnect attempt on
the shared connection:
- about 15 lines per instance per fault;
- bounded by its reconnect backoff, not by traffic.

`FallbackRateLimiter` logs once per 5 s breaker cycle and per limiter, so 22 lines per
instance in 60 s. Both are bounded by time. Neither is the "one line per operation" problem of
F6.

## F3: a lost api pod

**Before.**
- nginx spent its 5 s connect timeout on the dead pod for every request routed there, until
  readiness removed it after 10 s.
- **Throughput fell to 0-16 RPS for 10 s.**

**After.** Timeline of run 2, as second: requests / p95 ms:

```
before: 0:168/5008 1:16/5011 2:3/5017 3:0 4:0 5:23/5010 ... 9:1/5010 10:0  11:49/7
after:  0:173/1007 1:38/1015 2:41/1014 3:48/1009 ... 9:48/1013             10:78/7
```

- **Half the requests still pay 1 s**, the new connect timeout, before nginx retries them on
  the live pod. The other half is unaffected.
- **Throughput holds at about 45 RPS instead of near zero.** The window is still bounded by
  readiness: 7 s in run 1, 10 s in run 2.

**Not done.** ROADMAP 13.4 also listed an unavailable-replicas alert. It needs kube-state-metrics,
which neither the lab nor the repository's Prometheus has. `infrastructure/kubernetes/README.md`
documents the alert to add where the cluster runs it. Until then, `NexusTargetDown` and the
error-rate alerts cover a pod that is down for good.

**One 502 in run 2.** It was a request in flight on the pod when the SIGKILL landed. nginx does
not retry a request it already sent (`proxy-next-upstream "error timeout"` without
`non_idempotent`). That is deliberate: a write is never replayed blind. The client retries with
its `Idempotency-Key` (ADR-028).

## F4: full disk

**Before.**
- A full disk reached clients as 500s: 108, and 325 in run 1. Each came from a
  `JpaSystemException` with SQLSTATE 53100.
- 5 retries 10 s apart sent 3 events to the DLQ in run 1.

**After.**

| | 503 | 500 | DLQ |
|---|---|---|---|
| Run 1 | 986 | 0 | 0 |
| Run 2 | 961 | 0 | 0 |

- **Every failed write is a 503 `database_unavailable`.** Writes still fail while the disk is
  full; nothing can fix that. The answer is now "transient, retry later", which clients and
  alerts treat correctly.
- **Subscriptions back off without reaching the DLQ:** "retry in at most PT10S", then "PT30S",
  then "PT1M30S".
- **The relay logged "database unavailable" and "available again" once each.**
- **Detection, run 2:** `NexusOutboxLagging` went pending at 79.8 s, in addition to
  `NexusEventDeliveryFailures`.

**Left as is.** The outbox relay still logs one WARN per event per attempt for a failed
**delivery**: 42 events × 6 attempts in run 2. Those are per-event failures of the consumer
transaction, not a broker outage, and the event id is what an operator needs there. They stop
when the event succeeds or dies. The volume is bounded by the backoff, not by traffic.

## F5: a dead worker

**Before.**
- No alert, no log line.
- The api stayed healthy.
- The backlog reached 1,563 unseen.

**After.**
- **`nexus.outbox.lag`**, published by the api pods as well, crossed 60 s.
- **`NexusOutboxLagging` went pending at 69.5 / 72.7 s.**

The fault lasts 60 s and the alert's `for` is 2 min, so in the lab it never reaches firing: the
worker comes back and drains the backlog in about 42 s first. For a worker that stays dead, the
alert fires after about 3 min: 60 s of lag, plus 2 min of `for`, plus the scrape interval.

`rabbitmq-kill` and `disk-fill` (run 2) trigger it too. The gauge sees any reason the backlog
ages.

## F6: broker outage logged per event

**Before.** `OutboxRelay` logged 3,158 WARN lines in 60 s, one per event and attempt.

**After.**

| Line | Count |
|---|---|
| `outbox: broker unavailable (BrokerUnavailableException) - logged once; the end of the outage will be logged` | 1 |
| `outbox: broker available again after 62 s (30-31 operations affected)` | 1 |

The other 29 WARN lines come from Spring AMQP's listener container and the RabbitMQ client:
- 26 from `SimpleMessageListenerContainer`, while it reconnects;
- 2 more of its own;
- 1 connection reset.

They are bounded by its recovery interval.

**The relay now pauses 2 s after a broker failure** instead of trying the rest of the batch.
"Operations affected" counts those polls, not events.

## Verdict

- **Fixed: F1, F2, F4, F5 and F6**, on both runs, with the same direction and magnitude.
- **F3 is mitigated, not removed.** The cost of a lost pod fell from about 10 s of near-zero
  throughput to up to 10 s at half throughput, with one extra second per affected request. Only
  the readiness window can shorten it further: shorter probes cost false removals under GC
  pauses. The replicas alert waits for kube-state-metrics.
