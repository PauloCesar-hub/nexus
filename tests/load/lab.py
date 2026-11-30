#!/usr/bin/env python3
"""Load-test lab (ROADMAP 13.1). Standard library only; needs Docker.

Builds a THROWAWAY Docker network (never the compose stack or its database):
  Postgres 16 + pgvector, Redis, one API process (role api) and one worker (role worker),
  each on its own cpuset, then runs tests/load/scenario.js with k6 (pinned by digest) on the
  SAME Docker network for each stage of concurrent users, sampling CPU/memory/threads of every
  container and the database connections while it runs.

    docker build -t nexus-api:load apps/api
    python3 tests/load/lab.py --image nexus-api:load --out /tmp/nexus-load-1

The API container gets the Kubernetes pod limits (ADR-062: 2 CPU, 1 GiB, the same
JAVA_TOOL_OPTIONS), so a number measured here is "what ONE api pod does". Anything that
differs from production is listed in the report's environment block - do not compare runs whose
environment blocks differ.

Lab-only settings (each is a deviation, recorded in the report):
- the per-IP /auth limits are off, to register the synthetic accounts (as tests/operational);
- access tokens live 4 h, so a stage never refreshes mid-run (refresh is tested elsewhere);
per-user and per-tenant limits stay ON.
"""
import argparse
import http.client
import json
import os
import re
import secrets
import subprocess
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor

K6_IMAGE = "grafana/k6:1.4.2@sha256:3656673de3f30424e8ebcfa46acd9558d83b6a43612d0f668ffeac953950c6c7"
PG_IMAGE = "pgvector/pgvector:0.8.1-pg16"
REDIS_IMAGE = "redis:7-alpine"
MAIL_IMAGE = "axllent/mailpit:v1.34.0"
HERE = os.path.dirname(os.path.abspath(__file__))
WORDS = ["deploy", "latency", "billing", "login", "timeout", "cache", "queue", "report"]


def docker(*args, timeout=120, check=True):
    result = subprocess.run(["docker", *args], capture_output=True, text=True, timeout=timeout)
    if check and result.returncode != 0:
        raise RuntimeError(f"docker {' '.join(args[:3])}...: {result.stderr.strip()[:400]}")
    return result.stdout.strip()


def eventually(probe, seconds=180, every=1.0):
    deadline = time.monotonic() + seconds
    last = None
    while time.monotonic() < deadline:
        try:
            if probe():
                return
        except Exception as error:  # noqa: BLE001 - retried until the deadline
            last = error
        time.sleep(every)
    raise RuntimeError(f"timed out waiting ({last})")


class Lab:
    def __init__(self, args):
        self.args = args
        self.prefix = "nxload-" + secrets.token_hex(4)
        self.names = {r: f"{self.prefix}-{r}" for r in ("db", "redis", "mail", "api", "worker")}
        self.started = []
        self.db_password = secrets.token_hex(16)
        self.jwt = secrets.token_hex(32)
        self.user_password = "Load-test-" + secrets.token_hex(10)
        self.port = None
        self.local = threading.local()

    # ---------------------------------------------------------------- infrastructure
    def run(self, role, *options):
        self.started.append(self.names[role])
        docker("run", "-d", "--name", self.names[role], "--network", self.prefix, *options, timeout=180)

    def api_env(self):
        env = {
            "SPRING_PROFILES_ACTIVE": "load",
            "NEXUS_ALLOW_UNPROTECTED_DATA_STORES": "true",  # throwaway containers (ADR-072)
            "SPRING_DATASOURCE_URL": f"jdbc:postgresql://{self.names['db']}:5432/nexus",
            "SPRING_DATASOURCE_USERNAME": "nexus",
            "SPRING_DATASOURCE_PASSWORD": self.db_password,
            "NEXUS_JWT_SECRET": self.jwt,
            "NEXUS_JWT_EXPIRATION_MINUTES": "240",
            "NEXUS_REDIS_HOST": self.names["redis"],
            "NEXUS_MAIL_HOST": self.names["mail"],
            "NEXUS_REALTIME_FANOUT": "redis",
            "NEXUS_SECURITY_RATE_LIMIT_ENABLED": "false",
            "JAVA_TOOL_OPTIONS": "-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError",
        }
        for item in self.args.env:
            key, _, value = item.partition("=")
            env[key] = value
        if self.args.jfr:
            env["JAVA_TOOL_OPTIONS"] += " -XX:StartFlightRecording=filename=/tmp/nexus.jfr,dumponexit=true,settings=profile"
        return env

    def setup(self):
        a = self.args
        docker("network", "create", self.prefix)
        self.run("db", "--cpuset-cpus", a.db_cpus, "--memory", "2g", "--shm-size", "256m",
                 "-e", "POSTGRES_DB=nexus", "-e", "POSTGRES_USER=nexus", "-e", f"POSTGRES_PASSWORD={self.db_password}",
                 PG_IMAGE, "-c", "max_connections=200",
                 "-c", "shared_preload_libraries=pg_stat_statements", "-c", "pg_stat_statements.track=top")
        self.run("redis", "--cpuset-cpus", a.aux_cpus, "--memory", "256m", REDIS_IMAGE)
        self.run("mail", "--cpuset-cpus", a.aux_cpus, "--memory", "128m", MAIL_IMAGE)
        eventually(lambda: self.sql("SELECT 1") == "1")
        self.sql("CREATE EXTENSION IF NOT EXISTS pg_stat_statements")
        env = [x for k, v in self.api_env().items() for x in ("-e", f"{k}={v}")]
        self.run("api", "--cpuset-cpus", a.api_cpus, "--cpus", str(a.api_cpu_limit), "--memory", a.api_memory,
                 "--ulimit", "nofile=65536:65536", "-p", "127.0.0.1::8080",
                 *env, "-e", "NEXUS_RUNTIME_ROLES=api", a.image)
        self.port = int(docker("port", self.names["api"], "8080/tcp").rsplit(":", 1)[-1])
        eventually(lambda: self.request("GET", "/actuator/health/readiness")[0] == 200, seconds=240)
        self.run("worker", "--cpuset-cpus", a.aux_cpus, "--memory", "1g", *env, "-e", "NEXUS_RUNTIME_ROLES=worker", a.image)

    def teardown(self):
        for role in ("api", "worker"):
            if self.names[role] in self.started:
                logs = subprocess.run(["docker", "logs", self.names[role]], capture_output=True, text=True)
                with open(os.path.join(self.args.out, f"{role}.log"), "w") as f:
                    f.write(logs.stdout + logs.stderr)
        if self.args.jfr and self.names["api"] in self.started:
            docker("stop", "-t", "60", self.names["api"], check=False, timeout=90)
            docker("cp", f"{self.names['api']}:/tmp/nexus.jfr", os.path.join(self.args.out, "api.jfr"), check=False)
        if self.args.keep:
            print(f"kept: network {self.prefix}, containers {' '.join(self.started)}")
            return
        for name in reversed(self.started):
            docker("rm", "-f", "-v", name, check=False)
        docker("network", "rm", self.prefix, check=False)

    # ---------------------------------------------------------------- HTTP (seeding)
    def request(self, method, path, token=None, body=None, key=None):
        # One keep-alive connection per seeding thread: a new TCP connection per request through
        # Docker Desktop's port forward once dropped a request mid-seed.
        conn = getattr(self.local, "conn", None)
        if conn is None:
            conn = self.local.conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=30)
        headers = {"Accept": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if key:
            headers["Idempotency-Key"] = key
        payload = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            payload = json.dumps(body)
        try:
            conn.request(method, path, payload, headers)
            response = conn.getresponse()
            raw = response.read()
        except (OSError, http.client.HTTPException):
            conn.close()
            self.local.conn = None
            raise
        return response.status, (json.loads(raw) if raw and raw[:1] in b"{[" else None)

    def expect(self, status, method, path, token=None, body=None, also_after_retry=()):
        # Authenticated POSTs carry an Idempotency-Key (ADR-028), so a retry after a lost
        # response replays the first result instead of creating a second row.
        key = secrets.token_hex(16) if token and method == "POST" else None
        for attempt in range(4):
            try:
                actual, payload = self.request(method, path, token, body, key)
            except (OSError, http.client.HTTPException) as error:
                print(f"seed: {method} {path}: {type(error).__name__}, retry {attempt + 1}", flush=True)
                time.sleep(1 + attempt)
                continue
            if actual == status or (attempt > 0 and actual in also_after_retry):
                return payload
            raise RuntimeError(f"{method} {path}: expected {status}, got {actual} ({payload})")
        raise RuntimeError(f"{method} {path}: no response after 4 attempts")

    def account(self, label):
        email = f"load-{label}@example.invalid"
        creds = {"email": email, "password": self.user_password}
        # A lost response to a register that DID commit -> 409 on the retry: the account exists.
        self.expect(201, "POST", "/auth/register", body={**creds, "displayName": f"Load {label}"}, also_after_retry=(409,))
        session = self.expect(200, "POST", "/auth/login", body=creds)
        return {"email": email, "token": session["accessToken"]}

    def seed_org(self, index):
        a = self.args
        people = [self.account(f"{index}-{n}") for n in range(a.per_org)]
        owner = people[0]["token"]
        org = self.expect(201, "POST", "/organizations", owner, {"name": f"Load {index}", "slug": f"load-{index}"})["id"]
        project = self.expect(201, "POST", "/projects", owner, {
            "organizationId": org, "name": f"Load {index}", "key": f"LD{index}", "visibility": "ORGANIZATION"})["id"]
        for person in people[1:]:
            self.expect(201, "POST", f"/organizations/{org}/members", owner, {"email": person["email"], "role": "MEMBER"})
        issues = []
        for n in range(a.issues):
            title = f"{WORDS[n % len(WORDS)]} {WORDS[(n * 7 + index) % len(WORDS)]} seeded {n}"
            issue = self.expect(201, "POST", "/issues", people[n % len(people)]["token"], {
                "projectId": project, "title": title, "description": f"Seeded issue {n} of organization {index}."})
            issues.append(issue["id"])
            if n % 10 == 0:
                self.expect(201, "POST", f"/issues/{issue['id']}/comments", owner, {"body": f"Seed comment {n}"})
        sample = issues[:: max(1, len(issues) // 50)]
        return [{"token": p["token"], "organization": org, "project": project, "issues": sample} for p in people]

    def seed(self):
        begin = time.monotonic()
        with ThreadPoolExecutor(max_workers=self.args.seed_threads) as pool:
            per_org = list(pool.map(self.seed_org, range(self.args.orgs)))
        # Interleave: VU n -> account n % len, so consecutive VUs land in different organizations.
        accounts = [org[i] for i in range(self.args.per_org) for org in per_org]
        data = os.path.join(self.args.out, "data")
        os.makedirs(data, exist_ok=True)
        with open(os.path.join(data, "accounts.json"), "w") as f:
            json.dump(accounts, f)
        os.chmod(os.path.join(data, "accounts.json"), 0o644)
        # Let the worker drain the seed's outbox before measuring (the relay is not the subject).
        eventually(lambda: self.sql("SELECT count(*) FROM outbox_events WHERE published_at IS NULL AND dead_at IS NULL") == "0",
                   seconds=600, every=3)
        self.sql("VACUUM ANALYZE")
        return {"accounts": len(accounts), "organizations": self.args.orgs, "issues": int(self.sql("SELECT count(*) FROM issues")),
                "comments": int(self.sql("SELECT count(*) FROM issue_comments")), "seconds": round(time.monotonic() - begin, 1)}

    def sql(self, query):
        return docker("exec", self.names["db"], "psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-U", "nexus", "-d", "nexus",
                      "-c", query, timeout=600)

    # ---------------------------------------------------------------- sampling
    def sample_loop(self, path, stop, k6_name):
        names = [self.names["api"], self.names["worker"], self.names["db"], self.names["redis"]]
        with open(path, "a") as out:
            while not stop.is_set():
                at = time.time()
                record = {"t": round(at, 1), "containers": {}}
                running = names + ([k6_name] if k6_name in docker("ps", "--format", "{{.Names}}", check=False) else [])
                for line in docker("stats", "--no-stream", "--format", "{{json .}}", *running, check=False).splitlines():
                    entry = json.loads(line)
                    role = entry["Name"].rsplit("-", 1)[-1]
                    record["containers"][role] = {
                        "cpu": float(entry["CPUPerc"].rstrip("%") or 0),
                        "mem_mib": to_mib(entry["MemUsage"].split("/")[0]),
                        "pids": int(entry["PIDs"] or 0),
                    }
                try:
                    row = self.sql("""SELECT count(*), count(*) FILTER (WHERE state = 'active'),
                        count(*) FILTER (WHERE state LIKE 'idle in transaction%'),
                        count(*) FILTER (WHERE wait_event_type = 'Lock')
                        FROM pg_stat_activity WHERE datname = 'nexus' AND pid <> pg_backend_pid()""").split("|")
                    record["db"] = dict(zip(("connections", "active", "idle_in_tx", "lock_waits"), map(int, row)))
                except RuntimeError:
                    record["db"] = None
                out.write(json.dumps(record) + "\n")
                out.flush()
                stop.wait(max(0.0, 2.0 - (time.time() - at)))

    # ---------------------------------------------------------------- one stage
    def stage(self, vus, ramp, hold, label):
        a = self.args
        out = os.path.abspath(a.out)
        k6_name = f"{self.prefix}-k6"
        summary = f"/out/summary-{label}.json"
        samples = os.path.join(out, f"samples-{label}.jsonl")
        since = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())  # Z: docker reads a bare time as LOCAL
        self.sql("SELECT pg_stat_statements_reset()")
        stop = threading.Event()
        sampler = threading.Thread(target=self.sample_loop, args=(samples, stop, k6_name), daemon=True)
        sampler.start()
        started_at = time.time()
        result = subprocess.run([
            "docker", "run", "--rm", "--name", k6_name, "--network", self.prefix,
            "--cpuset-cpus", a.k6_cpus, "--memory", a.k6_memory, "--ulimit", "nofile=65536:65536",
            "-v", f"{os.path.join(out, 'data')}:/data:ro", "-v", f"{HERE}/scenario.js:/scripts/scenario.js:ro",
            "-v", f"{out}:/out", "--user", f"{os.getuid()}:{os.getgid()}",
            "-e", f"API=http://{self.names['api']}:8080", "-e", f"VUS={vus}", "-e", f"RAMP={ramp}", "-e", f"HOLD={hold}",
            "-e", f"OUT={summary}", K6_IMAGE, "run", "--quiet", "--no-color", "/scripts/scenario.js",
        ], capture_output=True, text=True, timeout=3600)
        stop.set()
        sampler.join()
        with open(os.path.join(out, f"k6-{label}.log"), "w") as f:
            f.write(result.stdout + result.stderr)
        captured = subprocess.run(["docker", "logs", "--since", since, self.names["api"]], capture_output=True, text=True)
        logs = captured.stdout + captured.stderr
        # Statements of the api AND the worker during the stage: calls, mean and total time.
        top = self.sql("""SELECT json_agg(t) FROM (SELECT calls, round(mean_exec_time::numeric, 3) AS mean_ms,
            round(total_exec_time::numeric, 1) AS total_ms, rows, left(regexp_replace(query, '\\s+', ' ', 'g'), 160) AS query
            FROM pg_stat_statements WHERE dbid = (SELECT oid FROM pg_database WHERE datname = 'nexus')
            ORDER BY total_exec_time DESC LIMIT 15) t""")
        totals = self.sql("""SELECT json_build_object('calls', coalesce(sum(calls), 0), 'total_ms', round(coalesce(sum(total_exec_time), 0)::numeric, 1))
            FROM pg_stat_statements WHERE dbid = (SELECT oid FROM pg_database WHERE datname = 'nexus')""")
        return {
            "statements": {"totals": json.loads(totals), "top": json.loads(top or "null")},
            "label": label, "vus": vus, "started_at": round(started_at, 1), "ramp": ramp, "hold": hold, "k6_exit": result.returncode,
            "api_log": {
                "errors": len(re.findall(r"^\S+\s+ERROR ", logs, re.M)),
                "warnings": len(re.findall(r"^\S+\s+WARN ", logs, re.M)),
                # Hikari timeouts: Hibernate's line (silenced since 13.2) or GlobalExceptionHandler's, one each per timeout.
                "pool_timeouts": max(logs.count("Connection is not available"), logs.count("Database unavailable")),
                "out_of_memory": logs.count("OutOfMemoryError"),
            },
            "api_restarts": int(docker("inspect", "-f", "{{.RestartCount}}", self.names["api"], check=False) or 0),
            "api_running": docker("inspect", "-f", "{{.State.Running}}", self.names["api"], check=False) == "true",
        }

    def environment(self):
        info = json.loads(docker("info", "--format", "{{json .}}"))
        a = self.args
        return {
            "revision": a.revision, "image": a.image,
            "image_id": docker("image", "inspect", a.image, "--format", "{{.Id}}"),
            "k6": K6_IMAGE, "postgres": PG_IMAGE, "docker_cpus": info["NCPU"],
            "docker_memory_gib": round(info["MemTotal"] / 2**30, 1), "arch": info["Architecture"],
            "api": {"cpuset": a.api_cpus, "cpu_limit": a.api_cpu_limit, "memory": a.api_memory},
            "db": {"cpuset": a.db_cpus, "memory": "2g", "max_connections": 200},
            "worker_and_redis_cpuset": a.aux_cpus, "k6": {"cpuset": a.k6_cpus, "memory": a.k6_memory},
            "api_env_overrides": a.env, "think_time_s": [0.5, 1.5], "jfr": a.jfr,
            "lab_deviations": ["per-IP /auth limits off (seeding)", "access token 240 min"],
        }


def to_mib(text):
    text = text.strip()
    m = re.match(r"([\d.]+)\s*([KMG]i?B|B)", text)
    if not m:
        return 0.0
    value, unit = float(m.group(1)), m.group(2)
    return round(value * {"B": 1 / 2**20, "KiB": 1 / 1024, "KB": 1 / 1024, "MiB": 1, "MB": 1, "GiB": 1024, "GB": 1024}[unit], 1)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--image", required=True)
    p.add_argument("--out", required=True, help="results directory (must not exist)")
    p.add_argument("--revision", default=subprocess.run(["git", "rev-parse", "--short", "HEAD"], capture_output=True,
                                                         text=True).stdout.strip() or "unknown")
    p.add_argument("--stages", default="100,1000,5000,10000")
    p.add_argument("--ramp", default="30s")
    p.add_argument("--hold", default="2m")
    p.add_argument("--warmup", default="60s", help="a 100-VU stage first (JIT, pools); reported, not compared")
    p.add_argument("--orgs", type=int, default=100)
    p.add_argument("--per-org", type=int, default=10)
    p.add_argument("--issues", type=int, default=200, help="seeded issues per project")
    p.add_argument("--seed-threads", type=int, default=8)
    p.add_argument("--api-cpus", default="0-1")
    p.add_argument("--api-cpu-limit", type=float, default=2.0)
    p.add_argument("--api-memory", default="1g")
    p.add_argument("--db-cpus", default="2-3")
    p.add_argument("--aux-cpus", default="4")
    p.add_argument("--k6-cpus", default="5-9")
    p.add_argument("--k6-memory", default="6g")
    p.add_argument("--env", action="append", default=[], help="extra API env KEY=VALUE (13.2 experiments)")
    p.add_argument("--jfr", action="store_true", help="record a JFR of the api for the whole run (out/api.jfr)")
    p.add_argument("--keep", action="store_true")
    args = p.parse_args()
    if os.path.exists(args.out):
        sys.exit(f"{args.out} exists: results are never overwritten")
    os.makedirs(args.out)
    args.out = os.path.abspath(args.out)

    lab = Lab(args)
    results = {"environment": None, "seed": None, "stages": []}
    try:
        lab.setup()
        results["environment"] = lab.environment()
        print("seeding...", flush=True)
        results["seed"] = lab.seed()
        print(f"seed: {results['seed']}", flush=True)
        if args.warmup and args.warmup != "0s":
            results["stages"].append(lab.stage(100, "10s", args.warmup, "warmup"))
        for vus in [int(v) for v in args.stages.split(",")]:
            print(f"stage {vus} VUs...", flush=True)
            results["stages"].append(lab.stage(vus, args.ramp, args.hold, str(vus)))
            if not results["stages"][-1]["api_running"]:
                print("the api stopped - no further stages", flush=True)
                break
    finally:
        with open(os.path.join(args.out, "run.json"), "w") as f:
            json.dump(results, f, indent=2)
        lab.teardown()
    subprocess.run([sys.executable, os.path.join(HERE, "report.py"), args.out], check=False)


if __name__ == "__main__":
    main()
