# 08 - Distributed systems

These lessons apply across the project. For examples, see notes [01](01-postgresql.md) to
[07](07-observability.md).

## 1. Permission can change between the check and the write

**The problem.** An admin starts creating an alert rule and passes the permission check. Before the
rule is saved, someone removes their admin role. Without protection, **the rule is created using a
permission they no longer have**. This is a time-of-check to time-of-use (TOCTOU) race.

**The rule.** Operational writes lock the project and the person's membership, then check access
again. A change of role must wait, or it is seen by the second check. People without permission
are turned away before they can take any locks.

**Source:** [ADR-043](../adr/ADR-043-operational-write-locks.md) and
`IncidentIntegrationTest#anAdminDemotedWhileWaitingForTheProjectCannotCreateARule`.

## 2. A limit can protect the system

**What happened.** Virtual threads looked like an easy improvement. At 1,000 users, they made no
difference. At 5,000, **84 to 86 % of requests failed**, with about 70,000 connection timeouts in
each run.

**Why.** Tomcat's 200 threads also **limited how many requests ran at once**. The others waited
without using a database connection or much memory. With virtual threads, thousands started
together and competed for 10 connections.

**The rule.** Before removing a limit, find out what it protects. If it is still needed, replace it
with a deliberate one. **A bigger connection pool was not the answer:** in the existing setup, an
average of about one connection was busy, and the CPU was the bottleneck.

**Source:** [ADR-064](../adr/ADR-064-tuning-from-load-findings.md).

## 3. A slow failure can spread

Each of these dependencies caused more trouble when it stopped responding than when it failed
quickly:

| Dependency | What happened when it hung |
|---|---|
| Redis | The API did not respond for 3 to 4 s. Up to 1,940 events were waiting |
| RabbitMQ | The relay stopped. The client could wait up to 10 minutes |
| An api instance with no response | Each request sent to it waited 5 s |

For Redis, a complete stop froze the API for a similar time, but left fewer events waiting (1,089).

**The rule.** Limit how long each call can wait, and how much work can wait behind it. Never hold a
scarce resource, such as a database connection, while waiting for an optional dependency.

**Source:** [ADR-027](../adr/ADR-027-rabbitmq-transport.md),
[ADR-066](../adr/ADR-066-resilience-from-chaos-findings.md) and the
[chaos report](../chaos/2026-11-27-chaos.md).

## 4. Tests can pass for the wrong reason

**We remove a protection and check that a test fails.** Several tests did not fail at first:

| Test | Why it passed without the protection |
|---|---|
| Ending sessions after a password change | Another part of the code also ended them. The tests now check the database |
| Undoing a failed event delivery | The test failed **before** writing anything, so there was nothing to undo |
| The assistant must not write data | Its requests were all invalid, so they never reached the code that wrote data |
| An unknown environment id in a metric sample | The API **accepted** both the real and the fake id, so the responses matched. The test now requires a refusal |

Each test had missed the code it was meant to check, or a second protection had hidden the problem.

**The rule.** For an important protection, see its test fail at least once. Add a **control** that
must succeed, such as the same request with your own id. A test also needs evidence that the
attack reached the code it was meant to test.

**Coverage does not replace this.** Coverage shows which code ran, not whether a test would notice
it going wrong.

**Source:** [ADR-020](../adr/ADR-020-refresh-tokens.md),
[ADR-025](../adr/ADR-025-transactional-outbox.md),
[AI security tests](../security/ai-security-tests.md) and the
[threat model](../security/threat-model.md#how-it-was-checked).

## 5. A fixed list will miss new routes

Our tests for access between tenants covered the routes someone had remembered to add. When we
removed the check that an alert rule belongs to the project in the URL, **none of the seven
existing test classes we ran noticed**. The new test did.

**We then got the impact wrong.** We wrote that another organization could have disabled the rule,
but we had not looked at the response or the database. When we repeated the attack, the audit
trail refused to record another tenant's event, so the change was rolled back. The real problem
was smaller: a 500 instead of a 404 revealed that the rule existed. **A failed test shows that
something changed, not what an attacker could do.**

**The rule.** Build the list from its source. One test now reads the API contract and attacks every
operation that takes an id. A new kind of id makes it fail until someone adds test data for it.
We use the same idea to check audit events, public routes, runbooks and the ADR list.

**Source:** `TenantRouteSweepIntegrationTest` and the
[threat model](../security/threat-model.md#how-it-was-checked).

## 6. One measurement is not enough

- **The same version can perform very differently.** Before tuning, two runs of the **same
  version** handled 799 and 397 requests per second at 5,000 users. One run of each version could
  have made almost any change look like a success.
- **Rare failures can be missed.** The full disk sent events to the DLQ in only one of two runs.
- **A test can fail at random because of how it is set up.** About 1 in 10 recent CI runs had run
  out of database connections. We measured a peak of **97** in a local run, against a limit of
  100. That explained failures that had looked random.

**The rule.** Measure each version at least twice, in the same environment, and report both
results. Do not just rerun a test that fails at random: **find the resource or timing it depends
on**.

**Source:** [ADR-063](../adr/ADR-063-load-testing.md),
[tuning report](../performance/2026-11-27-tuning.md),
[chaos report](../chaos/2026-11-27-chaos.md), and PR #120 for the connection limit
(`AbstractPostgresIntegrationTest`).

## 7. Documentation needs testing too

Checking the documents against the code and real commands found several mistakes:
- The README said `NEXUS_RUNTIME_ROLES=both` was valid. **It stops the application from starting.**
- The README said the worker sends account e-mails. The api sends them.
- The recovery steps for a failed index did not work.

**The rule.** If people will rely on a document, run its commands, compare its claims with the code
and say **what you did not check**. Use a test to check names, links and lists where possible.

**Source:** [reference pages](../reference/README.md),
[migrations.md](../operations/migrations.md#when-create-index-concurrently-fails) and the
[runbooks](../operations/runbooks.md#what-was-tested).

## Your turn

1. Choose a protection you think is well tested. Remove it and run its tests. Did the right one fail?
2. Where would you put a concurrency limit before trying virtual threads again? How would you choose
   its size?
3. Find another fixed list in the tests. Could it be built from its source?
