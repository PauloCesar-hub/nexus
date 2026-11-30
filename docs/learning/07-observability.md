# 07 - Observability

## 1. Every process was healthy, but the work had stopped

**What happened.** In the chaos lab, the worker was killed. The api stayed healthy, and no log or
alert showed a problem. Meanwhile, **1,563 events** were waiting.

**Why.** We monitored processes, but nothing measured whether events were being delivered. A dead
worker also cannot report that it is dead.

**The rule.**
- **Measure the result that matters:** the age of the oldest waiting event. It covers a dead or
  stuck worker, a broker outage and slow consumers.
- **Measure it somewhere that does not depend on the worker.** The api reports it too.

In the lab, the alert went pending after 69.5 / 72.7 s in the two runs. The fault was too short
for the alert to fire.

**This metric had its own gap:** it missed dead events ([04](04-outbox.md), lesson 5).

**Source:** [ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) and the
[post-mortem](../incidents/2026-11-27-worker-dead.md).

## 2. Too many logs can hide an outage

**What happened.** When RabbitMQ stopped, the relay logged a warning for each failed attempt. In
one run, that was **3,226 lines in 60 seconds**, just when someone would need to read the logs.

**The rule.** Log an outage once when it starts and once when it ends, with how long it lasted. Use
metrics for the individual failures. After the fix, each outage had **one** warning and one
recovery message from the relay. The other 29 warnings came from the RabbitMQ libraries.

**Source:** [chaos report](../chaos/2026-11-27-chaos.md), finding F6,
[before and after](../chaos/2026-11-27-resilience.md) and `OutageLogTest`.

## 3. A trace stops at async work unless you carry it across

**What happened.** Each event delivery started a **new** trace, so nothing linked it to the request
that had created the event.

**The rule.** Save the trace context with the event, send it with the RabbitMQ message, and resume
it when the event is delivered. If it is missing or invalid, start a new trace. **Tracing must
never stop delivery.**

**Source:** [ADR-045](../adr/ADR-045-trace-propagation-and-observability-stack.md) and
`BrokerTracePropagationIntegrationTest`.

## 4. "No data" does not mean zero

In PromQL, `errors / requests` returns **nothing** if there has never been an error. A dashboard
then shows "No data", which can look like a broken panel. An alert has nothing to compare.

**The rule.** Add `or vector(0)` when missing errors really means zero. **Do not use it when missing
data means the value is unknown.** If the outbox cannot be read, its metrics report NaN: the alerts
stay quiet instead of receiving a false zero. Other alerts cover the database outage.

**Source:** [ADR-046](../adr/ADR-046-dashboards.md), `OutboxLagMetrics` and `alert-rules.yml`.

## 5. Monitoring has a cost, and it can leak data

- **Cost:** monitoring every database connection and result as well as every query was too
  expensive. Keeping **only the queries** raised throughput at 5,000 users from 854 / 827 to
  1,091 / 1,189 requests per second in the lab. Nothing used the removed data.
- **Too many labels:** k6, our load-testing tool, stored a separate time series for each URL. With
  an id in every URL, there were more than 200,000. **k6 ran out of memory** once the API became
  faster.
- **Privacy:** one of Hibernate's loggers printed users' **e-mail addresses** when they tried to
  register twice. It is now off, and a test checks the output.

**The rule.** Keep the measurements someone uses. Never use an id, an e-mail or other unlimited
values as a metric label. Remember that libraries write logs too.

**Source:** [ADR-064](../adr/ADR-064-tuning-from-load-findings.md), the
[tuning report](../performance/2026-11-27-tuning.md) and [ADR-048](../adr/ADR-048-business-metrics.md).

## 6. Make sure an alert can fire

A wrong metric name does not cause an error. The alert simply **never fires**. Metric names also
change on the way to Prometheus: `nexus.outbox.lag`, measured in seconds, becomes
`nexus_outbox_lag_seconds`.

**The rule.** Create the failure and watch the alert fire. We did this with
`NexusOutboxDeadEvents`, and also checked that it cleared. **"Pending" is not "firing"**, so our
reports say which one we saw.

**Source:** the [ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) amendment and
["What was tested"](../operations/runbooks.md#what-was-tested) in the runbooks.

## Your turn

1. Choose an alert that has never been seen firing. How would you test it safely?
2. `NexusTargetDown` cannot detect a dead api pod. Why? What could?
3. Which Nexus metrics should use `or vector(0)`, and which should not?
