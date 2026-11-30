# Testing

> **Moved from the README on 2026-11-30.** This page was written for the backend up to roadmap
> 9.4 and has not been fully checked since. If it disagrees with the code, the
> [ADRs](../adr/README.md) or the [API contract](../api/openapi.json), they are right.

## Testing

```mermaid
flowchart TB
    subgraph proof["what a full run proves"]
        i["integration — 448 tests<br/>Testcontainers PostgreSQL, real Tomcat,<br/>real concurrency, Mailpit, RabbitMQ"]
        u["unit — domain rules, value objects,<br/>services with Mockito"]
        a["architecture — ArchUnit<br/>layering, AFTER_COMMIT, optimistic locking,<br/>audit coverage, automation acyclicity"]
        t["tenant escapes · EXPLAIN assertions · timing ·<br/>outbox delivery · idempotency · realtime"]
    end
    u --> i
    a --> u
    i --> t
```

| Layer | Covers | Command |
|---|---|---|
| Unit | Domain rules, value objects, services with Mockito, cursor codec, exception handlers | `./mvnw -B test -Dgroups='!integration'` |
| Architecture | Layering, listener phases, optimistic-locking discipline, audit coverage, acyclicity | part of the unit job |
| Integration | Real Spring + Tomcat, Testcontainers PostgreSQL, Mailpit, RabbitMQ, Redis, concurrency, tenant escapes, EXPLAIN | `./mvnw -B verify -Dgroups='integration'` |

The suite deliberately contains the tests a demo would skip:

- **tenant escape**: an attacker who is a member of a *different real*
  organization gets a byte-identical `404`, and the database is untouched — also
  with wrong inputs (stale version), because error paths can run before the
  tenant check; the other tenant's child id is also tried under the caller's own
  scope;
- **real races**: optimistic locking over HTTP (10 writers, 20 rounds), duplicate
  registration, issue-number allocation, label attach, last-OWNER demotion,
  two metric samples opening one incident, two deployments to one environment,
  a cancel racing a step;
- **login timing**: medians for unknown e-mail vs wrong password stay between
  0.5× and 2.0× (measured ~1.0× after ROADMAP 1.4);
- **throttle burst**: 20 parallel logins produce exactly 5 `401` and 15 `429`
  without deadlocking the pool;
- **no audit, no action**: a trigger refuses the audit INSERT and the change
  rolls back;
- **outbox**: rolled-back change leaves no row; two relays drain 40 events with
  exactly-once delivery; a failing consumer backs off, then dead; poison is dead
  at once; a paused broker delays but never kills;
- **idempotency**: same key + same body replays and does not repeat the write;
  different body → `422`; `5xx`/`429` release the key;
- **notifications**: the actor is never notified; a recipient who lost access
  gets nothing; leaving the org deletes their notifications there;
- **realtime**: subscriptions are deny-by-default and access is re-checked on
  every outgoing message;
- **mail after commit**: a rolled-back registration sends nothing.

<details>
<summary><b>Verification log — 2026-11-25, roadmap 9.1 + the in-flight 9.2 work</b></summary>

| What was run | Result |
|---|---|
| `JAVA_HOME=<temurin-25> ./mvnw -B clean test -Dgroups='!integration'` | **394 tests, 0 failures, 0 errors**, BUILD SUCCESS |
| `JAVA_HOME=<temurin-25> ./mvnw -B clean verify -Dgroups='integration'` | **448 tests, 0 failures, 0 errors**, BUILD SUCCESS (~6 min, Testcontainers PostgreSQL) |
| Checkstyle | gating in CI (`config/checkstyle/checkstyle.xml`); not run locally for this README |
| OWASP dependency-check | gating at CVSS ≥ 7 in CI; not run locally for this README |

Environment: Temurin **25.0.5.1** (25+37-LTS), macOS, Docker 29.9.2. The tree
under test was the working tree as it stood on 2026-11-25, **including the
uncommitted 9.2 changes** (`TraceParents`, `V27`, the broker `traceparent`
header, the JDBC-span dependency) and the owner's untracked `tests/operational/`
directory. It was copied to a temporary directory before running: the workspace's
`target/` was held by another build, and `clean` refused to delete it.

What that means, precisely: **842 tests green on this tree**, not on `develop`.
Checkstyle and OWASP were not executed here — they are CI gates, and this README
does not claim otherwise.

Always use `./mvnw clean …` when verifying: the IDE writes `.class` files into
`target/` and Maven's incremental build can otherwise skip compilation — a false
"it compiles" (ADR-011).

</details>
