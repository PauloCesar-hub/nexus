# Chaos lab (ROADMAP 13.3)

Faults injected into a throwaway lab shaped like the Kubernetes deployment, with steady traffic
running. Results go to a directory you name, never into the repository. Interpreted reports live
in `docs/chaos/`. Decisions: ADR-065.

```bash
docker build -t nexus-api:chaos apps/api
python3 tests/chaos/chaos.py --image nexus-api:chaos --out /tmp/nexus-chaos-1                  # all experiments, ~45 min
python3 tests/chaos/chaos.py --image nexus-api:chaos --out /tmp/nexus-chaos-2 --only redis-blackhole,disk-fill
```

Needs Docker with **10 CPUs** and about 7 GiB, Python 3.10+, standard library only. Every
image is pinned by digest in `chaos.py`.

| File | What |
|---|---|
| `chaos.py` | Builds the lab, seeds it through the ingress, runs each experiment, writes `report.md` and one `result.json` per experiment |
| `traffic.js` | k6: 40 users, 0.3-0.5 s think time (~100 RPS), 80 % reads / 20 % writes. Prints every request and every acknowledged write |
| `prometheus.yml`, `otel-collector.yaml` | The detection path: OTLP -> collector -> Prometheus with the **repository's** `infra/observability/alert-rules.yml` |

**When an experiment fails,** its fault and its traffic are removed, the next ones still run, and the
run ends with an error. If either one cannot be removed, the run stops, and the report lists the
experiments that did not run. The report is written after each experiment, so stopping early keeps it.
`python3 -B tests/chaos/test_chaos.py` tests this without Docker. CI does not run it.

## The lab

| Container | cpuset | Memory | Plays |
|---|---|---|---|
| api-1, api-2 | 0-1, 2-3 | 1 GiB each | Two api pods at their **limits** (ADR-062) |
| worker | 6 | 768 MiB | The worker Deployment |
| Postgres 16 | 4-5 | 1.5 GiB | Data on a **512 MiB filesystem** (tmpfs volume kept mounted by a holder container), `--restart on-failure` |
| Redis, RabbitMQ, Mailpit | 7 | | No Redis persistence |
| nginx | 8 | | **The ingress**, with ingress-nginx's defaults (next pod on a connect error or timeout, 3 tries, no passive health checks) and the connect timeout of `infrastructure/kubernetes/base/ingress.yaml` |
| k6 | 8 | 512 MiB | On the same Docker network |
| collector, Prometheus | 9 | | Scrape and evaluation every 5 s |

**Endpoints.** A thread in `chaos.py` plays the endpoints controller. It probes each pod's
`/actuator/health/readiness` every 5 s (1 s timeout) and takes the pod out of the ingress after
2 failures, which is the api's `readinessProbe`.

**Restarts.** Nothing restarts a killed container except the experiment. The fault lasts exactly
`--fault-seconds`, which models a lost pod or node rather than a quick kubelet restart. The
exception is Postgres, which restarts on failure, as a container would.

## An experiment

The sequence is:
1. **Steady state.** Both pods are in the ingress, and the outbox and queues are at rest.
2. **30 s of traffic.**
3. **The fault, for 60 s.**
4. **The fault removed,** then 120 s of observation.

| Experiment | Fault |
|---|---|
| `cpu-stress` | 4 busy loops on api-1's cores |
| `api-kill` | api-1 SIGKILLed |
| `worker-kill` | the worker SIGKILLed |
| `rabbitmq-kill` | RabbitMQ SIGKILLed |
| `redis-kill` | Redis SIGKILLed |
| `redis-blackhole` | Redis drops every packet it sends: a hung Redis, with TCP open and no answer |
| `db-latency` | +20 ms on every packet Postgres sends (`tc netem`) |
| `db-packet-loss` | Postgres drops 10 % of the packets it sends |
| `disk-fill` | Postgres' filesystem filled to 100 % (ENOSPC) |

**What is recorded:**
- **Impact:**
  - failed requests by kind (status, or `no_response`);
  - p50/p95/p99 during the fault;
  - a per-second timeline.
- **Detection:**
  - readiness transitions;
  - Prometheus alerts, pending and firing, with the time they began;
  - WARN/ERROR log lines grouped by logger. Ids and e-mails are masked.
- **Recovery:**
  - seconds from the fault's removal to 10 consecutive healthy seconds (no failure, and p95
    within 2x the steady p95);
  - seconds until the async backlog (outbox plus queues) is back to its steady level.
- **Integrity:**
  - every write acknowledged with a 201 is in the database;
  - new dead outbox events and DLQ messages are counted.

**Limits:**
- The k6 and host clocks are those of the same Docker VM, so they agree to within milliseconds.
- At about 100 RPS the pods are far from their limits. `cpu-stress` shows contention only when
  the pod is busy.
- The alert rules' `for:` (2-10 min) is longer than a 60 s fault. An alert that went
  **pending** shows the expression saw the fault. Firing would take longer.
