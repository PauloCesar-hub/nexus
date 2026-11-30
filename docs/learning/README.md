# Engineering notebook

What building Nexus taught us: what went wrong, why, and the rule that came out of it. These notes
help engineers learn from the project. They are not a tutorial or a full description of it.

| Note | The main lesson |
|---|---|
| [01 PostgreSQL](01-postgresql.md) | Checking first and writing later is a race unless the database enforces the rule |
| [02 Redis](02-redis.md) | An optional dependency can still take the system down |
| [03 RabbitMQ](03-rabbitmq.md) | A hung broker is harder to handle than a dead one |
| [04 Outbox](04-outbox.md) | "The event is saved" does not mean "someone will notice if it fails" |
| [05 Idempotency](05-idempotency.md) | Record that the work was done in the same transaction as the work |
| [06 Kubernetes](06-kubernetes.md) | Two replicas reveal assumptions that one replica hides |
| [07 Observability](07-observability.md) | Monitor whether the work gets done, not only whether processes are running |
| [08 Distributed systems](08-distributed-systems.md) | A test that has never failed has not proved anything yet |
| [Rate limiting](rate-limiting.md) | Three algorithms compared and measured |
| [RabbitMQ or Kafka](rabbitmq-vs-kafka.md) | Why we chose RabbitMQ, and what would change that |

## Where notes 01 to 08 come from

**They were written together on 2026-11-30**, not while each part was being built, as this notebook
originally intended. They use only what the project recorded: ADRs, tests, mutation results, and
load and chaos reports. Each lesson links to its source. They **do not describe anyone's personal
experience**: nobody's memories or opinions were added.

- **The source is right.** If a note and its source disagree, trust the source and fix the note.
- **Numbers belong to their tests.** Load and chaos numbers come from one laptop.
- **Each note ends with "Your turn".** Those questions are left unanswered on purpose. Answer them
  in your own words, and try the suggested experiment in a throwaway copy of the code, such as a
  separate `git worktree`. Never run one against a shared database.

## Adding a lesson

Write it while the problem is fresh:

1. **What happened:** what you saw, with numbers if you have them.
2. **Why:** the cause, not only the symptom.
3. **The rule:** what to do from now on, and the test that checks it, if there is one.
4. **Source:** a link to the ADR, test or report.

Include wrong guesses. They are often the most useful part.
