# 06 - Kubernetes

These lessons come from a local kind cluster and the chaos lab. **Nexus has never run on a
production cluster.**

## 1. The second replica logged users out

**What happened.** With two web replicas, users were sometimes logged out when their access token
expired. The browser had sent several requests at once, and they reached **different** replicas.
Both replicas used the same refresh token. The API treated the second use as theft and ended the
session.

**Why.** Each replica made sure it refreshed a session only once at a time, but that protection
lived in **its own memory**. The replicas did not share it. The single-replica limit had already
been written down, and the first two-replica browser test ran straight into it.

**The solution was a compromise.** A token can now be reused for up to 10 s after it is replaced,
at most 8 times, and only while the session is active. An earlier decision had **rejected** such a
window, because it weakens theft detection. The owner chose it over sticky sessions, and the
threat model lists the risk.

**The rule.** Look for in-memory state that only works with one replica. Run end-to-end tests with
**at least two replicas**. If new evidence changes a decision, record both decisions.

**Source:** [ADR-020](../adr/ADR-020-refresh-tokens.md) and its amendment, and
[ADR-062](../adr/ADR-062-kubernetes.md).

## 2. A lost pod slows traffic until it is removed

**What happened.** In the chaos lab, one of two api instances was killed, and its address stopped
responding. Traffic fell to almost nothing for up to 10 s. Every request sent to it waited **5 s**
before trying the other instance. Soon all the test users were waiting.

Reducing that wait to 1 s helped: **about 45 requests per second instead of almost none**, down
from a normal 98. The slowdown still lasted 7 s in one run and 10 s in the other.

**The rule.** The connection timeout sets the **cost** of each failed attempt. Readiness checks set
**how long** requests keep reaching the lost pod. Checking more often can remove healthy pods
during short pauses.

**Source:** [chaos report](../chaos/2026-11-27-chaos.md), finding F3, and
[before and after](../chaos/2026-11-27-resilience.md).

## 3. Network rules can be part of your security

The api uses `X-Forwarded-For` to find a user's address for login limits, so **anyone who can
reach it directly could fake that address**. Nexus trusts this header only from the pod network.
That is safe because network rules let only the web pods and the Ingress reach the api.

**The rule.** If one protection depends on another, write that down and test both. The test also
checks that an **allowed** pod can connect. Without it, a broken network would look like a
successful block.

**Source:** [ADR-056](../adr/ADR-056-client-address-behind-trusted-proxies.md) and
[ADR-062](../adr/ADR-062-kubernetes.md).

## 4. Restarting the app does not fix the database

Readiness checks the database, and liveness **does not**:
- **Failed readiness** stops sending traffic to a pod.
- **Failed liveness** restarts it. If liveness checked the database, one outage would restart every
  pod. They would all then reconnect at once, just as the database was recovering.

RabbitMQ and Redis are in neither check, because the api can work without them.

**The rule.** Liveness should fail only for problems that a restart can fix.

**Source:** [ADR-062](../adr/ADR-062-kubernetes.md) and the health settings in `application.yml`.

## 5. Valid files can still be wrong

Running the cluster revealed problems in the test setup:
- **The overlay's own resources did not use the base's namespace,** so the test dependencies went
  to `default`.
- **Docker Desktop accepted IPv6 connections but did not pass them on.** Names ending in
  `.localhost` used IPv6 first, so requests never arrived.

**The rule.** Checking the files is not enough: start the system, and make real requests through
its normal entry point. When you find a mistake, consider adding a check so it cannot return.

**Source:** [ADR-062](../adr/ADR-062-kubernetes.md), "Found by the e2e".

## Your turn

1. Find the parts of `apps/web` that keep state in memory. Which ones would be wrong with three
   replicas?
2. Readiness checks run every 5 s, and two failures remove a pod. Explain the 7 s and 10 s results.
   What would checking every second risk?
3. Add a new service that needs the api. Which network rule must change, and what does that mean
   for `X-Forwarded-For`?
