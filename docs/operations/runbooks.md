# Alert runbooks

One section per alert in `infra/observability/alert-rules.yml`. The section has the alert's name,
and the alert's `runbook` annotation links to it. `AlertRunbooksTest` fails if an alert has no
section, or a section has no alert.

**The incident does not carry the link.** Nexus turns a platform alert into an incident with the
title "<alert name>: <summary>". Search this page for the alert name.

**Where these alerts exist:** only where Prometheus and Alertmanager run. The Kubernetes
manifests do not deploy them (see [container view](../architecture/container-view.md)).

## First five minutes

1. **Acknowledge the incident** in the operations project.
2. **See what else is firing.** Several alerts often share one cause. Start with the
   dependencies, in this order: PostgreSQL, the api and worker, RabbitMQ, Redis.
3. **Check what changed:** the last deployment, migration or configuration change.
4. **Write what you do** as notes on the incident. They become the post-mortem.

An incident never resolves itself. When the alert clears, Nexus adds a note. A person resolves
the incident once the cause is known.

**Never do these:**
- **Delete rows from `outbox_events`, or purge a queue or a DLQ.** The events are lost for good.
- **Edit `audit_events`.** Triggers refuse it, and it is the record of what happened.
- **Paste event payloads, queue messages or tokens** into an incident or a chat. Ids, event types
  and error class names are enough.

## Commands used below

**Read-only SQL.** Open `psql` with your own access to the Nexus database.

```sql
-- Q1. Dead outbox events, by cause
SELECT event_type, last_error, attempts, count(*),
       min(dead_at)::timestamp(0) AS first, max(dead_at)::timestamp(0) AS last
FROM outbox_events WHERE dead_at IS NOT NULL AND dismissed_at IS NULL
GROUP BY 1, 2, 3 ORDER BY 4 DESC;

-- Q2. The outbox backlog
SELECT count(*) AS pending, now() - min(created_at) AS oldest,
       count(*) FILTER (WHERE attempts > 1) AS retrying
FROM outbox_events WHERE published_at IS NULL AND dead_at IS NULL;

-- Q3. Why events are waiting
SELECT event_type, last_error, count(*), max(attempts)
FROM outbox_events WHERE published_at IS NULL AND dead_at IS NULL
GROUP BY 1, 2 ORDER BY 3 DESC LIMIT 10;

-- Q4. What the database connections are doing
SELECT state, wait_event_type, count(*), max(now() - xact_start) AS longest_tx
FROM pg_stat_activity WHERE datname = current_database()
GROUP BY 1, 2 ORDER BY 3 DESC;

-- Q5. Who blocks whom
SELECT pid, now() - xact_start AS tx_age, state, pg_blocking_pids(pid) AS blocked_by,
       left(query, 60) AS query
FROM pg_stat_activity WHERE cardinality(pg_blocking_pids(pid)) > 0;

-- Q6. Database size
SELECT pg_size_pretty(pg_database_size(current_database()));
```

**Kubernetes:**

```bash
kubectl -n nexus get pods -o wide
kubectl -n nexus describe pod <pod>              # events, probe failures, OOMKilled
kubectl -n nexus logs <pod> --since=15m
kubectl -n nexus logs <pod> --previous           # why it restarted
kubectl -n nexus rollout history deployment/nexus-api
```

**RabbitMQ,** on the broker host or container:

```bash
rabbitmqctl -q list_queues name messages_ready messages_unacknowledged consumers
```

## NexusTargetDown

**Severity:** SEV1. Prometheus has not been able to scrape a target for 2 minutes.

**What it means** depends on the `job` label. The incident title names the job too:
- **`otel-collector`:** metrics from the api and the worker are not arriving. **The other Nexus
  alerts may stay silent meanwhile.** Check the application directly.
- **`rabbitmq`:** the broker is probably down. See
  [NexusOutboxLagging](#nexusoutboxlagging). Users can keep working.
- **`postgres` or `redis`:** this is the **exporter**, not necessarily the database. Check both.

**It does not cover api or worker pods.** They push their metrics through the collector, so
Prometheus never scrapes them. **A dead api pod does not raise this alert.** The worker is
covered by NexusOutboxLagging.

**Do:**
1. Check whether the component is running. If it is, look at the network and the exporter.
2. If PostgreSQL is down, treat it as a full outage: every request needs it.
3. Restart the failed component only after saving its logs.

## NexusHighErrorRate

**Severity:** SEV1. More than 5 % of requests have returned a 5xx for 5 minutes.

**Check:**
1. **Which error.** The Grafana dashboard **Nexus - API**, or the
   `nexus_api_errors_total{status, code}` metric, separates them:
   - **`database_unavailable` (503):** the database cannot serve requests. Go to step 2.
   - **Generic 500:** probably a bug. Look for `Unhandled exception` in the api logs and open the
     trace with its `trace_id`. Go to step 3.
   - **Assistant errors (503):** the AI provider is failing. See [ai.md](ai.md).
2. **The database:**
   - Is it reachable? Run Q4.
   - **Is its disk full?** Reads work and every write fails. Check Q6 and the volume's free space.
   - Are there too many connections? See
     [NexusConnectionPoolSaturated](#nexusconnectionpoolsaturated).
3. **Did it start with a deployment?** Compare the start time with
   `kubectl -n nexus rollout history deployment/nexus-api`.

**Do:**
- **Full disk:** **expand the volume.** Writes recovered within about 1 s in the
  [chaos lab](../chaos/2026-11-27-chaos.md), with no restart. Never delete files from the
  PostgreSQL data directory, WAL included. Then check for dead events (Q1) and messages in the
  DLQs.
- **A bad release:** deploy the previous release by digest ([images.md](images.md)). The previous
  release works on the current schema; never undo a migration ([migrations.md](migrations.md)).
  **After a rollback, check Q1.** The older version cannot read event types that only the newer
  one knows, and marks those events as dead.

- **Pods of a new version keep exiting with `Detected failed migration`:** follow
  [migrations.md](migrations.md#when-create-index-concurrently-fails). Read it before changing
  anything in `flyway_schema_history`.

## NexusHighLatency

**Severity:** SEV3. The p95 latency has been above 1 s for 10 minutes.

**Check:**
1. **Is [NexusConnectionPoolSaturated](#nexusconnectionpoolsaturated) firing too?** Start there.
2. **Where the time goes:** open a slow request in Tempo. Its trace shows each SQL and Redis call.
   - **Many short SQL calls:** check the network to the database. A request makes about 6 to 8
     round trips, so 20 ms more per trip adds over 100 ms.
   - **One slow SQL call:** check Q5 for locks. If there are none, look at the query plan.
   - **About 250 ms in Redis:** a hung Redis. The limiter falls back after each timeout (ADR-066).
3. **Is it only the assistant?** Its answers normally take seconds.
4. **Are the pods at their CPU limit?** Check `kubectl -n nexus top pods` and the HPA. Both need a
   metrics provider. Without one, the HPA does not scale.
5. **Did a pod just disappear?** For up to about 10 s, some requests wait 1 s for it. That is too
   short to raise this alert on its own.

**Do:**
- If CPU is the limit, raise the HPA's `minReplicas`. **Each new pod can open 10 more database
  connections**, so check `max_connections` first.
- Do not change the pool size or the GC during an incident. Each needs a measured comparison
  (ADR-064).

## NexusConnectionPoolSaturated

**Severity:** SEV3. Requests have been waiting for a database connection for 5 minutes. Each
instance has 10. A request that waits longer than 3 s gets a 503.

**Check:**
1. **Q4.** Look for:
   - **`idle in transaction` with a high `longest_tx`:** something holds a transaction open.
   - **Many sessions waiting on `Lock`:** run Q5.
   - **Mostly `active` with short transactions:** a slow database or real load. See
     [NexusHighLatency](#nexushighlatency).
2. **Q5.** Follow `blocked_by` to the session that is not blocked itself. Q5 does not list that
   session: find its `pid` in `pg_stat_activity`. Common causes are a manual session left open
   and a migration.

**Do:**
- **A forgotten manual session:** ask its owner to end it. If nobody can, run
  `SELECT pg_terminate_backend(<pid>);`, and only on the session at the start of the chain. Its
  transaction is rolled back. **Never end a migration's session** without reading
  [migrations.md](migrations.md#when-create-index-concurrently-fails): it can stop new instances
  from starting.
- **Do not increase the pool size.** With locks or a slow database, it only adds more waiting
  requests.

## NexusEventDeliveryFailures

**Severity:** SEV3. Event deliveries have kept failing for 10 minutes. They are retried, so
nothing is lost yet. **Without a fix, the events end up dead or in a DLQ.**

| Where | Attempts | Time before giving up |
|---|---|---|
| Outbox | 10 | About 8.5 minutes of waits, plus processing. **Broker failures do not use up attempts** |
| RabbitMQ subscription | 8 | Up to about 37 minutes of waits, plus processing |

**Check:**
1. **Q3** for failures in the outbox. `last_error` is only the error's class name.
2. **The worker logs:** `failed (attempt N)` gives the event and queue. Full stack traces appear
   only on the last attempt. The trace of a failed delivery may show more.
3. **One event type or all of them?** One type points to its consumer. All of them point to the
   database or the broker.

**Do:**
- Fix the cause before the attempts run out. Pending events are retried on their own.
- Afterwards, check Q1 and the DLQs for events that had already given up.

## NexusOutboxLagging

**Severity:** SEV2. The oldest waiting event has been more than 60 s old for 2 minutes. Requests
still work. **Notifications, automations, realtime updates and deployment steps are late.** Dead
events do not count as lag.

**Check:**
1. **Is the worker running?** Look at `kubectl -n nexus get pods` and its logs. A dead worker may
   leave no error in the logs: this alert can be the only sign.
2. **Is RabbitMQ down?** This applies only when messaging is enabled. The worker logs one WARN
   when the outage starts, `outbox: broker unavailable ... logged once`, and one INFO when it
   ends.
3. **Q3:** are the same events failing? See
   [NexusEventDeliveryFailures](#nexuseventdeliveryfailures).
4. **Q2, twice, a minute apart.** If `pending` is falling, it is already recovering. If it grows
   while the worker runs without errors, events arrive faster than it delivers them.

**Do:**
- **Worker down:** save its logs, then `kubectl -n nexus rollout restart deployment/nexus-worker`.
- **Broker down:** restore it. **Do not disable messaging as a workaround.** Messages already in
  RabbitMQ would stay there with no consumer.
- **Too many events for one worker:** add a replica. Several can run safely
  (`FOR UPDATE SKIP LOCKED`): `kubectl -n nexus scale deployment/nexus-worker --replicas=2`.
  **The next `kubectl apply` sets it back to 1.**

**Recovery:** in the chaos lab, about 1,500 events drained in about 42 s. The alert clears on its
own.

## NexusOutboxDeadEvents

**Severity:** SEV2. The outbox holds events that **will never be delivered without someone's
help**. Dead events are never purged, so the alert keeps firing until each one is replayed or
dismissed.

**Check:**
1. **Q1** groups them by cause.
   - **`poison: ...`:** this version cannot read the event. It died on its first attempt. It
     usually follows a rollback, or a change to an event's format.
   - **Any other error:** the event failed all 10 attempts. Find the final error in the worker
     logs: `failed 10 times - dead`.
   - **The log says `exhausted its reservation attempts`:** the last attempt was cut off before it
     could record a result, most likely by a crash. `last_error` is then empty, or still shows an
     **earlier** attempt's error.
2. **Is the cause fixed?** Otherwise the events will die again. For `poison`, that means running a
   version that can read the event.

**Replay.** This is safe only with **both** of these:
- **The cause is fixed.**
- **The event is less than 30 days old.** Consumers remember for 30 days which events they have
  handled. **After that, a consumer that had already handled the event could run it again.** Ask
  the team that owns the consumer before replaying an older event.

Consumers decide from the current state, so a replayed event may correctly do nothing.

```sql
-- One event
UPDATE outbox_events SET dead_at = NULL, attempts = 0, available_at = now()
WHERE id = '<event id>' AND dead_at IS NOT NULL AND dismissed_at IS NULL AND published_at IS NULL;

-- Every event with one cause. Compare the count with Q1, then COMMIT or ROLLBACK.
BEGIN;
UPDATE outbox_events SET dead_at = NULL, attempts = 0, available_at = now()
WHERE dead_at >= now() - interval '2 hours' AND dismissed_at IS NULL
  AND last_error = '<error from Q1>'
  AND occurred_at > now() - interval '29 days';
-- COMMIT;   or   ROLLBACK;
```

For an empty error, use `last_error IS NULL`. The two-hour window limits the replay to this incident. Widen it if the events died earlier. The
worker picks up the events within about a second. Run Q1 again a few minutes later. An event
that fails every attempt again takes about 8.5 minutes to die.

**Dismiss an event that must not be replayed.** This stops its alert and keeps the event in the
table. **Never delete it.**

1. **Ask the team that owns the consumer.** Dismissing an event means that its work will **never
   happen automatically**.
2. **Write on the incident** the event's id, who made the decision and why. The table stores only a
   fixed reason, so that customer data never ends up there.
3. **Choose a reason:**

   | Reason | Use it when |
   |---|---|
   | `HANDLED_MANUALLY` | Someone has already done the work another way |
   | `NO_LONGER_RELEVANT` | The work is no longer needed, for example because its project is archived |
   | `UNSAFE_TO_REPLAY` | Replaying it could repeat work or cause harm, and the work is not needed or is tracked elsewhere |

4. **Dismiss one event at a time,** and check that the result is `UPDATE 1`:

   ```sql
   UPDATE outbox_events SET dismissed_at = now(), dismissal_reason = '<reason>'
   WHERE id = '<event id>' AND dead_at IS NOT NULL AND dismissed_at IS NULL;
   ```

The database accepts only dead events and the reasons above. **It also refuses to replay a
dismissed event** (`chk_outbox_dismissal`), even with an older replay command. **Do not paste that
error into an incident or a chat:** PostgreSQL's `Failing row contains (...)` line can include the
event's payload. Copy only the constraint's name. If the decision was
wrong, record that on the incident and undo it. Then you can replay the event:

```sql
UPDATE outbox_events SET dismissed_at = NULL, dismissal_reason = NULL WHERE id = '<event id>';
```

**During the rollout,** instances of the previous version still count dismissed events. The alert
may keep firing until every instance has been updated.

## NexusDeadLetters

**Severity:** SEV2. A RabbitMQ DLQ holds messages that failed every attempt, or could not be read.
This happens only when messaging is enabled. The queues are `nexus.notifications.dlq` and
`nexus.deployments.dlq`.

**Check:**
1. **Why the message failed,** in the worker logs: `failed 8 times - sent to the DLQ` or
   `unreadable message ... sent to the DLQ`.
2. **The message itself,** in the RabbitMQ management UI: open the queue, then **Get messages**
   with **Nack message requeue true**. That puts the message back; the automatic ack mode
   **removes** it. The `x-nexus-failure` header has the error class. **Do not copy the payload.**

**Replay. Fix the cause first:** a replayed message gets **only one attempt**, because its attempt
count is kept. If it fails, it goes straight back to the DLQ. The same 30-day limit applies as in
[NexusOutboxDeadEvents](#nexusoutboxdeadevents). **The command moves every message in the DLQ.**
If any of them must not be replayed, stop and ask the team that owns the consumer.

The commands use the Shovel plugin. It keeps each message's id, so an event that was already
handled is skipped. Replace the queue name if needed:

```bash
rabbitmq-plugins enable rabbitmq_shovel
rabbitmqctl set_parameter shovel replay-dlq '{"src-protocol":"amqp091","src-uri":"amqp://","src-queue":"nexus.notifications.dlq","src-delete-after":"queue-length","dest-protocol":"amqp091","dest-uri":"amqp://","dest-queue":"nexus.notifications","ack-mode":"on-confirm"}'
rabbitmqctl -q list_queues name messages_ready
rabbitmqctl -q list_parameters          # empty once the shovel has finished and removed itself
rabbitmq-plugins disable rabbitmq_shovel
```

It moves the messages that were in the DLQ when it started, then removes itself. **Wait for that
before disabling the plugin.** If messages return to the DLQ, the cause is not fixed.

Deployments are safe to replay: the worker does nothing if the deployment has already moved on.

## What was tested

On 2026-11-30, in throwaway containers with the same PostgreSQL and RabbitMQ images as compose:

| Procedure | Tested |
|---|---|
| Q1-Q4, Q6 and both replay updates | Run against the real `outbox_events` table. Q1 and the updates had dead events to work on. Q2 and Q3 had no pending ones |
| Q5 | Run with no blocked session, so it returned nothing |
| `NexusOutboxDeadEvents`, from start to finish | With the packaged application, the chaos lab's collector and this repository's alert rules. Scraping and evaluation ran every 5 s (normally 15 s). The metric arrived as `nexus_outbox_dead`. The alert **fired 89 s** after two events died, and cleared once none were left |
| Dismissing an event | `OutboxDismissalIntegrationTest` runs the dismiss command. Dismissed events no longer count as dead and stay in the table. They cannot be replayed, and the relay and purge leave them alone. **Not tested:** dismissing during a rollout, or the alert clearing in Prometheus |
| Q1, both replay updates, dismissing and undoing a dismissal | Copied from this page and run on a throwaway database with `outbox_events` and V31 to V33. `ROLLBACK` changed nothing. `COMMIT` changed only the matching events, not those that were dismissed, over 29 days old, outside the two-hour window or dead for another reason. Forgetting to replace `<reason>` was refused. No application was running |
| Replaying one dead event while the application runs | The event was delivered. An event of an unknown type died again at once. **Not tested:** that a replay skips work already done. No consumer had recorded the delivered event (`processed_events` stayed empty). ADR-028's tests cover that protection |
| DLQ replay | Run on 3 sample messages: all moved with their id and headers, and the shovel removed itself. No Nexus consumer was running |
| Kubernetes commands, scaling, rollback, ending a session, the RabbitMQ UI steps | **Not tested** for this page |
| Diagnosis steps | Based on the code and the chaos lab. **No real production incident has used them** |

**Keep this page honest:** after an incident, correct any step that was wrong or missing.
