# RabbitMQ vs Kafka for Nexus (learning note for ADR-027)

The brief asked for this comparison. We chose RabbitMQ for **this** system,
at **this** stage. Here is why, and what would change the answer.

| | RabbitMQ (chosen) | Kafka |
|---|---|---|
| Model | Smart broker: exchanges route to queues; a message is gone once acked | Distributed, partitioned, append-only log; consumers track offsets |
| Our workload | Low-volume domain events: a few per user action | Built for very high throughput streams |
| Routing | Topic exchange `<context>.<Event>`, bindings per subscriber, no code | Topic per event family; consumers filter or one topic per type |
| Retry / DLQ | Native: dead-letter exchanges, TTL retry queue, manual ack | Not native: retry topics and DLQ topics are built by the application or framework |
| Ordering | Per queue, and lost under retries or competing consumers | Per partition (choose the key), kept by one consumer per partition |
| Replay / reprocessing | Not after ack (the outbox keeps 7 days of history) | First-class: reset an offset and re-read the log |
| Ops for one developer | One container, management UI, low memory | KRaft cluster, partitions, retention tuning: more moving parts |
| Exactly-once | No. At least once plus idempotent consumers (5.3) | Transactions plus idempotent producer, inside Kafka only; side effects still need idempotency |

## Why RabbitMQ here
1. **We already have the source of truth and the replay**: the outbox in
   Postgres. Kafka's log would duplicate that role.
2. **Per-consumer retry and DLQ out of the box** match the failure modes we
   care about: a notification provider down, a poison event.
3. **Volume is tiny.** The cost of running Kafka buys nothing yet.
4. **Ordering is not relied on.** Consumers decide from current state
   (ADR-025), so Kafka's partition ordering is not a deciding advantage.

## What would make us reconsider
- **Event streaming and analytics:** replaying months of history into new
  read models, or materialized views.
- Sustained high throughput, or very **wide fan-out** across many
  independent teams.
- A hard **ordering per aggregate** requirement that idempotent,
  state-based consumers cannot meet.

In that case: keep the outbox, swap the relay's `EventBroker` implementation
(the port already exists), and key partitions by tenant or aggregate id.
