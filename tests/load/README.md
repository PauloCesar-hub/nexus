# Load tests (ROADMAP 13.1)

k6 against a throwaway lab. Results go to a directory you name, never into the repository.
Interpreted reports live in `docs/performance/`.

```bash
docker build -t nexus-api:load apps/api
python3 tests/load/lab.py --image nexus-api:load --out /tmp/nexus-load-1            # 100, 1000, 5000, 10000 VUs
python3 tests/load/lab.py --image nexus-api:load --out /tmp/nexus-load-2 --jfr \
    --env SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=20 --stages 1000,5000           # a 13.2 experiment
python3 tests/load/report.py /tmp/nexus-load-1                                      # re-render report.md
```

Needs Docker with **10 CPUs** for the default cpusets (Docker Desktop: Settings > Resources),
and ~8 GiB. Python 3.10+, standard library only.

| File | What |
|---|---|
| `lab.py` | Builds the lab, seeds it through the API, runs one k6 stage per VU count, samples resources, tears it all down |
| `scenario.js` | The user model and the operation mix |
| `report.py` | `report.md` from the run: p50/p95/p99, RPS, failures by kind, CPU, memory, threads, DB connections |

## The lab

| Container | cpuset | Memory | Notes |
|---|---|---|---|
| api (`NEXUS_RUNTIME_ROLES=api`) | 0-1 | 1 GiB | The **Kubernetes pod limits** (ADR-062), the same `JAVA_TOOL_OPTIONS`. A result = one api pod |
| Postgres 16 + pgvector | 2-3 | 2 GiB | `max_connections=200` |
| worker + Redis | 4 | 1 GiB + 256 MiB | Outbox relay and consumers; realtime/cache/limits over Redis |
| k6 (pinned by digest) | 5-9 | 6 GiB | ~0.45 MiB per VU: 10,000 VUs need ~4.6 GiB. On the same Docker network: no host port forwarding in the path |

Each container has its own cores, so the load generator does not steal the api's CPU. The k6
CPU column in the report shows whether k6 itself became the limit. If it reaches its cores,
the stage measured k6, not Nexus.

**Seed** (through the API, so every row is valid):
- 100 organizations of 10 accounts each;
- one project per organization, with 200 issues (20,000 in total) and a comment on every tenth.

**Lab-only deviations**, recorded in the report:
- The per-IP `/auth` limits are off, to register 1,000 accounts from one address.
- Access tokens live 240 minutes, so no stage refreshes mid-run.

Per-user and per-tenant limits stay **on**.

## The user model

- **One VU is one person.** It does an action, then pauses for 0.5-1.5 s. This is a closed
  model: N users offer about N requests per second, and a slow server slows its users down.
  Read RPS together with latency.
- **The mix is 85 % reads and 15 % writes:**
  - list issues 33 %, get issue 20 %, full-text search 10 %, comments 10 %, projects 7 %, `/me` 5 %;
  - create issue 8 %, with an `Idempotency-Key`;
  - status change 5 %, a read then a version-conditioned PATCH (a 409 is expected and not a
    failure);
  - comment 2 %.
- **Accounts are shared round-robin.** At 10,000 VUs:
  - an account carries ~10 VUs, about 10 req/s against a limit of 50/s;
  - an organization carries ~100 VUs, about 100 req/s against a limit of 500/s.

  The limits are not what is measured, and any 429 is reported.

**Only the hold phase is reported.** Each stage ramps up for 30 s and then holds for 2 minutes.
k6 tags every request with its phase, and the resource samples are cut to the same window.

## Reading a result

- **failed %** counts every outcome other than 2xx or the expected 409. It is split into:
  - 429 (rate limited);
  - 5xx;
  - transport (no response: refused, reset or timed out, with k6's timeout at 30 s).
- **api CPU** is in % of one core, so 200 % is both of the pod's cores. Saturated CPU plus
  rising latency means compute-bound. Idle CPU plus rising latency means something is waiting,
  and these columns show where:
  - DB active connections, against the pool size of 10;
  - threads;
  - `pool_timeouts` in the api log (Hikari's `Connection is not available`).
- **`--jfr`** records a Java Flight Recorder file of the api (`out/api.jfr`). Read it with
  `jfr print --events jdk.ThreadPark,jdk.ExecutionSample ...` or JDK Mission Control.
- **Never quote a number without its environment block.** Before you compare two runs, check
  that their environment blocks match.
