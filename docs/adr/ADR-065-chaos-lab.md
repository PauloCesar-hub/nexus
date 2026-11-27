# ADR-065 - Chaos lab: faults against a Kubernetes-shaped lab, judged by the real alert rules

**Status:** Accepted
**Date:** 2026-11-27

## Context

ROADMAP 13.3 asks for these faults:
- kill an API instance, the worker, Redis and RabbitMQ;
- add latency, drop packets, fill the disk, stress the CPU.

For each one, the report gives Failure, Impact, Detection, Recovery, Root Cause and Fix.

`tests/operational` (`--only chaos`) already kills RabbitMQ, the worker and Postgres
mid-transaction. It checks idempotent retries and exactly-once effects with ONE api and no
traffic. It does not show what a user sees while a fault lasts, nor whether anything would
notice.

## Decision

**A separate lab, `tests/chaos/chaos.py`, shaped like the deployment (ADR-062).**
- **Two api pods at their limits.** A pod can be lost without losing the service: that is the
  question "kill an API instance" asks.
- **The ingress is nginx with ingress-nginx's defaults:** the next pod on a connect error or
  timeout, 3 tries, 5 s connect timeout, no passive health checks.
- **A thread plays the endpoints controller** with the api's real `readinessProbe` (5 s period,
  1 s timeout, 2 failures). A pod leaves the ingress the way it leaves a Service, not sooner.

**Detection is judged by what EXISTS.** The app exports over OTLP to a collector, and Prometheus
evaluates the repository's own `infra/observability/alert-rules.yml`, mounted read-only.
- **Nothing is written for the lab.** An experiment either moved an existing alert to pending or
  firing, or it was not detected.
- **Scrape and evaluation run every 5 s.** The rules' windows and `for:` are untouched, so a
  rule's `for:` longer than the fault is itself a finding.

**Faults are real at the layer they name.**
- **Kills are `SIGKILL`.** The container's IP stops answering, as on a lost node.
- **Network faults are `tc netem`** in the target's network namespace: +20 ms delay, 10 % loss, and
  100 % loss for a HUNG Redis. A hung dependency (TCP open, no answer) is worse than a dead one
  (connection refused).
- **Disk full is real ENOSPC** on a 512 MiB filesystem that holds Postgres' data. It never
  touches the Docker host's disk. A holder container keeps the tmpfs volume mounted, so a
  Postgres restart keeps its data, as with a PersistentVolume.
- **CPU stress is busy loops** on the same cores as one pod.

**What counts as recovered.** Ten consecutive seconds with no failure and p95 within 2x the
steady p95. For the async side, the backlog (unpublished outbox plus queued messages) back to its
steady level. "Exactly zero" is meaningless with traffic running.

**Integrity is checked, not assumed.** Every write acknowledged with a 201 must be in the
database. New dead outbox events and DLQ messages are counted.

**Images are pinned by digest** (ADR-059). Raw results stay out of git: they contain lab tokens.
Reports live in `docs/chaos/`.

## Consequences

- **The first run found six problems** (`docs/chaos/2026-11-27-chaos.md`). In short:
  1. a hung Redis freezes the API for about 4 s and holds pooled connections;
  2. a hung Redis stalls event delivery for minutes;
  3. a lost pod costs up to 10 s of near-zero throughput through the ingress' connect timeout;
  4. a full disk answers some writes with 500 and outlasts the subscription retry budget;
  5. a dead worker is invisible;
  6. a dead broker floods the logs.

  Their fixes are ROADMAP 13.4. That item re-runs this lab and compares before and after.
- **Not a CI gate.** A full run takes about 45 minutes and 7 GiB.
- **The lab runs at about 100 RPS,** far from a pod's limits. It shows how failures propagate,
  not capacity. CPU contention needs the load lab (ADR-063).
- **Not covered here:**
  - Postgres failover, which needs a replica (12.4);
  - a zone outage;
  - the web BFF.
