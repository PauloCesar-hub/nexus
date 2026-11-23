# Engineering notebook

Not documentation for a recruiter — this is the record of what was actually
learned while building each piece. One file per topic, written as it's
implemented, not retroactively:

```
01-postgresql.md
02-redis.md
03-rabbitmq.md
04-outbox.md
05-idempotency.md
06-kubernetes.md
07-observability.md
08-distributed-systems.md
```

Nothing here yet — Sprint 0 hasn't produced a topic worth writing up. The
first real candidate will likely be `01-postgresql.md`, once the optimistic
locking behavior in the `issues` table gets exercised by real concurrent
writes in a later sprint.
