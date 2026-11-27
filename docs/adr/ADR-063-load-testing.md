# ADR-063 - Load testing: k6 against one pod's limits, in an isolated lab

**Status:** Accepted
**Date:** 2026-11-27

## Context

ROADMAP 13.1 asks for k6 load tests at 100, 1,000, 5,000 and 10,000 concurrent users. The
report must give p50/p95/p99, RPS, error rate, CPU and memory, explain why, and never claim a
number without the measurement.

There was no load test before this. `tests/operational` (Python) has a short performance probe
inside a resilience lab, but it does not separate the load generator from the system under test.

The only machine available is a developer laptop: Docker Desktop with 10 CPUs and 7.75 GiB.
A number from it says nothing about a cloud node. A number with an unknown environment says
nothing at all.

## Decision

**Tooling.** k6, as a container pinned by digest, on the SAME Docker network as the api. There
is no host port forwarding in the request path: Docker Desktop's forward once dropped a request
during seeding. The lab is `tests/load/lab.py`, standard library only: it builds a throwaway
network, seeds through the API, runs one k6 stage per VU count, samples resources and tears
everything down. It never touches the compose stack or its database.

**What is measured: one api pod.**
- **The api container gets the Kubernetes limits** (ADR-062): 2 CPU, 1 GiB, the same
  `JAVA_TOOL_OPTIONS`. A result reads as "one pod does X", and capacity planning multiplies by
  the HPA's replicas.
- **Every container has its own cpuset.** Postgres, worker plus Redis, and k6 each have their
  own cores, so the generator cannot steal the api's CPU. k6's own CPU and memory are reported:
  a stage where k6 is saturated measured k6, not Nexus.

**The user model is closed.**
- **One VU is one person:** an action, then a pause of 0.5-1.5 s, with 85 % reads and 15 %
  writes (the mix is in `tests/load/README.md`).
- **A slow server slows its users down,** as real users do, so RPS is reported together with
  latency.
- **We did not choose an open model (arrival rate).** It answers a different question, the
  maximum sustainable rate. It would also not match the roadmap's "concurrent users".

**Rate limits stay on.** Accounts are shared round-robin (1,000 accounts in 100
organizations), which keeps every account and every tenant well under its limit (ADR-035) even
at 10,000 VUs. A 429 is still counted. Only two settings are relaxed, and only in the lab, both
recorded in the report:
- the per-IP `/auth` limits are off, to seed 1,000 accounts;
- access tokens live 240 minutes, so nothing refreshes mid-stage.

**Reporting.**
- **Only the hold phase counts.** k6 tags every request with its phase, and the resource
  samples are cut to the same window.
- **Each report carries the environment block** (image id, cpusets, limits, overrides). Runs
  with different blocks are not compared.
- **Failures are split by kind:** 429, 5xx, and transport (no response).
- **The expected 409** of a concurrent status change (ADR-002) is not a failure.
- **Per stage, `pg_stat_statements` gives SQL calls per request and DB time per request.** That
  is how an N+1 or a slow query shows up without reading code.
- **Explaining comes from a profile, not a guess.** `--jfr` records a Java Flight Recorder file
  of the api for a SEPARATE run. Its overhead must not be in the reported numbers.

**Reports** live in `docs/performance/` with the conclusions. The raw results stay out of git:
they contain lab tokens, and they are large.

## Consequences

- **Not a CI gate yet.** A shared runner has noisy neighbours, which makes p99 meaningless
  there. CI can gate a SHORT smoke run later, with a tolerance band.
- **Laptop numbers are relative.** They compare versions of Nexus on the same machine (13.2). A
  production capacity claim needs the same lab on the target nodes (12.4).
- **The 10,000 VU stage needs about 4.6 GiB for k6** (about 0.45 MiB per VU), which is more than
  half of this machine's Docker memory. Where k6 could not hold a stage, the report says so and
  gives no number for it.
