#!/usr/bin/env python3
"""Chaos lab (ROADMAP 13.3). Standard library only; needs Docker.

Builds a THROWAWAY Docker network (never the compose stack or its database) shaped like the
Kubernetes deployment (ADR-062): two api pods at their limits behind an ingress, one worker,
Postgres, Redis, RabbitMQ, plus the observability path that decides DETECTION
(OTLP -> collector -> Prometheus with the repository's alert-rules.yml). Then, for each
experiment, with steady traffic running (tests/chaos/traffic.js, k6):

    30 s steady state -> fault for --fault-seconds -> fault removed -> --observe-seconds

and records, per experiment:
- Impact: failed requests by kind, latency, per-second timeline;
- Detection: readiness transitions, Prometheus alerts (pending/firing) and WARN/ERROR logs;
- Recovery: seconds from the fault's removal to a steady second-by-second state again, and to
  an empty outbox and empty queues;
- Integrity: every write acknowledged with a 201 is in the database; no event dead or in a DLQ.

    docker build -t nexus-api:chaos apps/api
    python3 tests/chaos/chaos.py --image nexus-api:chaos --out /tmp/nexus-chaos-1
    python3 tests/chaos/chaos.py --image nexus-api:chaos --out /tmp/nexus-chaos-2 --only redis-blackhole

The ingress is nginx with ingress-nginx's defaults (retry the next pod on a connect error or
timeout, 3 tries, no passive health checks) and the connect timeout the deployed Ingress
manifest sets (ADR-066). A pod leaves it only the way
it leaves a Service: a thread here plays the endpoints controller, probing readiness every 5 s
(timeout 1 s) and removing a pod after 2 failures - the api's readinessProbe (ADR-062).
Nothing restarts a killed container but the experiment itself: the fault lasts exactly
--fault-seconds, a lost pod or node rather than a quick kubelet restart.
"""
import argparse
import base64
import http.client
import json
import os
import re
import secrets
import statistics
import subprocess
import sys
import threading
import time
import urllib.parse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor

IMAGES = {
    "db": "pgvector/pgvector:0.8.1-pg16@sha256:33198da2828a14c30348d2ccb4750833d5ed9a44c88d840a0e523d7417120337",
    "redis": "redis:7-alpine@sha256:7f7d30b7fdd09467bac58198a1f166dd69789d348d4fe859cccb20e0cf287fbe",
    "rabbitmq": "rabbitmq:4.1.4-management-alpine@sha256:5cbd7145b0306399ad68422c3350b6cbd1bb95704b39f5896480e5b6d4238a04",
    "mail": "axllent/mailpit:v1.34.0@sha256:23a2ef85bc50853ab3093645d1d64679afd8887e89da5e48a88940c172591a4e",
    "otel-collector": "otel/opentelemetry-collector-contrib:0.166.0@sha256:3e18fe04181de50bdd72e23ad4a4d6214b54351e63d496f1c58127cc4541ad7f",
    "prometheus": "prom/prometheus:v3.1.0@sha256:6559acbd5d770b15bb3c954629ce190ac3cbbdb2b7f1c30f0385c4e05104e218",
    "nginx": "nginx:1.29-alpine@sha256:5616878291a2eed594aee8db4dade5878cf7edcb475e59193904b198d9b830de",
    "k6": "grafana/k6:1.4.2@sha256:3656673de3f30424e8ebcfa46acd9558d83b6a43612d0f668ffeac953950c6c7",
    # tc (netem), dd and a shell: network faults, the disk filler and the CPU hog.
    "tools": "nicolaka/netshoot:v0.14@sha256:7f08c4aff13ff61a35d30e30c5c1ea8396eac6ab4ce19fd02d5a4b3b5d0d09a2",
}
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APIS = ("api-1", "api-2")
CPUSETS = {"api-1": "0-1", "api-2": "2-3", "db": "4-5", "worker": "6", "aux": "7", "edge": "8", "obs": "9"}
PROBE_PERIOD, PROBE_FAILURES = 5, 2          # the api's readinessProbe (infrastructure/kubernetes/base/api.yaml)
# The ingress' connect timeout comes from the DEPLOYED manifest (ADR-066), so the lab measures
# what Kubernetes would run. ingress-nginx's default is 5 s.
INGRESS_YAML = os.path.join(ROOT, "infrastructure", "kubernetes", "base", "ingress.yaml")


def ingress_connect_timeout():
    with open(INGRESS_YAML) as f:
        m = re.search(r'nginx\.ingress\.kubernetes\.io/proxy-connect-timeout:\s*"(\d+)"', f.read())
    return int(m.group(1)) if m else 5


LOG_LINE = re.compile(r"^\S+\s+(WARN|ERROR)\s.*?\s([\w.$]+)\s+:\s(.*)$")
EMAIL = re.compile(r"[\w.+-]+@[\w-]+(\.[\w-]+)*\.[a-z]{2,}", re.IGNORECASE)


def docker(*args, timeout=180, check=True):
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


def percentile(values, q):
    if not values:
        return None
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, int(q * len(ordered)))]


class Lab:
    def __init__(self, args):
        self.args = args
        self.prefix = "nxchaos-" + secrets.token_hex(4)
        self.started = []
        self.volume = self.prefix + "-pgdata"
        self.secret = secrets.token_hex(16)
        self.jwt = secrets.token_hex(32)
        self.user_password = "Chaos-" + secrets.token_hex(10)
        self.local = threading.local()
        self.ready = {api: False for api in APIS}
        self.transitions = []
        self.alerts = []
        self.stop = threading.Event()
        self.nginx_lock = threading.Lock()

    def name(self, role):
        return f"{self.prefix}-{role}"

    # ---------------------------------------------------------------- infrastructure
    def run(self, role, *options, image=None, command=()):
        self.started.append(self.name(role))
        docker("run", "-d", "--name", self.name(role), "--network", self.prefix, "--network-alias", role,
               *options, image or IMAGES[role], *command)

    def api_env(self, instance):
        env = {
            "SPRING_PROFILES_ACTIVE": "chaos,otel",
            "NEXUS_ALLOW_UNPROTECTED_DATA_STORES": "true",  # throwaway containers (ADR-072)
            "SPRING_DATASOURCE_URL": "jdbc:postgresql://db:5432/nexus",
            "SPRING_DATASOURCE_USERNAME": "nexus",
            "SPRING_DATASOURCE_PASSWORD": self.secret,
            "NEXUS_JWT_SECRET": self.jwt,
            "NEXUS_JWT_EXPIRATION_MINUTES": "240",
            "NEXUS_REDIS_HOST": "redis",
            "NEXUS_MAIL_HOST": "mail",
            "NEXUS_RABBIT_HOST": "rabbitmq",
            "NEXUS_RABBIT_USER": "nexus",
            "NEXUS_RABBIT_PASSWORD": self.secret,
            "NEXUS_MESSAGING_ENABLED": "true",
            "NEXUS_REALTIME_FANOUT": "redis",
            "NEXUS_SECURITY_RATE_LIMIT_ENABLED": "false",
            "NEXUS_OTEL_COLLECTOR": "otel-collector",
            "MANAGEMENT_OTLP_METRICS_EXPORT_STEP": "5s",
            "SPRING_APPLICATION_JSON": json.dumps(
                {"management": {"opentelemetry": {"resource-attributes": {"service.instance.id": instance}}}}),
            "JAVA_TOOL_OPTIONS": "-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError",
        }
        for item in self.args.env:
            k, _, v = item.partition("=")
            env[k] = v
        return [x for k, v in env.items() for x in ("-e", f"{k}={v}")]

    def setup(self):
        docker("network", "create", self.prefix)
        # Postgres data on a SIZE-LIMITED filesystem, so "disk full" is real (ENOSPC) without
        # touching the Docker host's disk. A holder container keeps the tmpfs volume mounted, so
        # the data survives a Postgres restart (as a PersistentVolume would).
        docker("volume", "create", "--driver", "local", "--opt", "type=tmpfs", "--opt", "device=tmpfs",
               "--opt", f"o=size={self.args.pg_disk},uid=999,gid=999", self.volume)
        self.run("holder", "--cpuset-cpus", CPUSETS["obs"], "--memory", "1g", "-v", f"{self.volume}:/data",
                 image=IMAGES["tools"], command=("sleep", "infinity"))
        self.run("db", "--cpuset-cpus", CPUSETS["db"], "--memory", "1536m", "--shm-size", "256m",
                 "--restart", "on-failure", "-v", f"{self.volume}:/var/lib/postgresql/data",
                 "-e", "POSTGRES_DB=nexus", "-e", "POSTGRES_USER=nexus", "-e", f"POSTGRES_PASSWORD={self.secret}",
                 command=("-c", "max_connections=200", "-c", "max_wal_size=256MB"))
        self.run("redis", "--cpuset-cpus", CPUSETS["aux"], "--memory", "128m",
                 command=("redis-server", "--save", "", "--appendonly", "no"))
        self.run("rabbitmq", "--cpuset-cpus", CPUSETS["aux"], "--memory", "512m", "-p", "127.0.0.1::15672",
                 "-e", "RABBITMQ_DEFAULT_USER=nexus", "-e", f"RABBITMQ_DEFAULT_PASS={self.secret}")
        self.run("mail", "--cpuset-cpus", CPUSETS["aux"], "--memory", "64m")
        self.run("otel-collector", "--cpuset-cpus", CPUSETS["obs"], "--memory", "256m",
                 "-v", f"{HERE}/otel-collector.yaml:/etc/otelcol/config.yaml:ro",
                 command=("--config=/etc/otelcol/config.yaml",))
        self.run("prometheus", "--cpuset-cpus", CPUSETS["obs"], "--memory", "256m", "-p", "127.0.0.1::9090",
                 "-v", f"{HERE}/prometheus.yml:/etc/prometheus/prometheus.yml:ro",
                 "-v", f"{ROOT}/infra/observability/alert-rules.yml:/etc/prometheus/alert-rules.yml:ro")
        eventually(lambda: self.sql("SELECT 1") == "1")
        eventually(lambda: docker("exec", self.name("rabbitmq"), "rabbitmq-diagnostics", "-q", "check_running") is not None)
        self.prom_port = int(docker("port", self.name("prometheus"), "9090/tcp").rsplit(":", 1)[-1])
        a = self.args
        # api-1 first: it runs Flyway alone, then api-2 and the worker start on a migrated schema.
        for api in APIS:
            self.run(api, "--cpuset-cpus", CPUSETS[api], "--cpus", "2", "--memory", "1g",
                     *self.api_env(api), "-e", "NEXUS_RUNTIME_ROLES=api", image=a.image)
            eventually(lambda api=api: self.probe(api), seconds=240)
        self.run("worker", "--cpuset-cpus", CPUSETS["worker"], "--memory", "768m",
                 *self.api_env("worker"), "-e", "NEXUS_RUNTIME_ROLES=worker", image=a.image)
        self.ready = {api: True for api in APIS}
        os.makedirs(os.path.join(a.out, "nginx"), exist_ok=True)
        self.write_nginx()
        self.run("nginx", "--cpuset-cpus", CPUSETS["edge"], "--memory", "128m", "-p", "127.0.0.1::80",
                 "-v", f"{os.path.join(a.out, 'nginx')}:/etc/nginx/conf.d:ro")
        self.port = int(docker("port", self.name("nginx"), "80/tcp").rsplit(":", 1)[-1])
        eventually(lambda: self.request("GET", "/actuator/health/readiness")[0] == 200)
        eventually(lambda: any(q.get("consumers", 0) for q in self.queues_raw()), seconds=180)

    def teardown(self):
        self.stop.set()
        for role in (*APIS, "worker"):
            if self.name(role) in self.started:
                logs = subprocess.run(["docker", "logs", self.name(role)], capture_output=True, text=True)
                with open(os.path.join(self.args.out, f"{role}.log"), "w") as f:
                    f.write(EMAIL.sub("<email>", logs.stdout + logs.stderr))
        if self.args.keep:
            print(f"kept: network {self.prefix}, containers {' '.join(self.started)}")
            return
        for name in reversed(self.started):
            docker("rm", "-f", "-v", name, check=False)
        docker("volume", "rm", self.volume, check=False)
        docker("network", "rm", self.prefix, check=False)

    # ---------------------------------------------------------------- the ingress and its endpoints
    def ip(self, role):
        return docker("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", self.name(role),
                      check=False)

    def write_nginx(self):
        servers = [f"server {self.ip(api)}:8080 max_fails=0;" for api in APIS if self.ready[api] and self.ip(api)]
        servers = servers or ["server 127.0.0.1:1 max_fails=0;  # no ready endpoint: 502"]
        # ingress-nginx defaults: retry the next endpoint on a connect error or timeout (a request
        # already sent is never replayed: non-idempotent methods are not retried after sending).
        conf = f"""upstream api {{
    {chr(10).join('    ' + s for s in servers).strip()}
    keepalive 64;
}}
server {{
    listen 80;
    access_log off;
    location / {{
        proxy_pass http://api;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_connect_timeout {self.args.connect_timeout}s;
        proxy_read_timeout 60s;
        proxy_send_timeout 60s;
        proxy_next_upstream error timeout;
        proxy_next_upstream_tries 3;
    }}
}}
"""
        with open(os.path.join(self.args.out, "nginx", "default.conf"), "w") as f:
            f.write(conf)

    def probe(self, api):
        ip = self.ip(api)
        if not ip:
            return False
        probe = ["wget", "-q", "-T", "1", "-O", "/dev/null", f"http://{ip}:8080/actuator/health/readiness"]
        if self.name("nginx") in self.started:
            return subprocess.run(["docker", "exec", self.name("nginx"), *probe], capture_output=True, timeout=10).returncode == 0
        return subprocess.run(["docker", "run", "--rm", "--network", self.prefix, IMAGES["tools"], *probe],
                              capture_output=True, timeout=30).returncode == 0

    def endpoints_controller(self):
        failures = {api: 0 for api in APIS}
        while not self.stop.wait(PROBE_PERIOD):
            changed = False
            for api in APIS:
                try:
                    ok = self.probe(api)
                except subprocess.TimeoutExpired:
                    ok = False
                failures[api] = 0 if ok else failures[api] + 1
                ready = ok or (self.ready[api] and failures[api] < PROBE_FAILURES)
                if ready != self.ready[api]:
                    self.ready[api] = ready
                    self.transitions.append({"t": time.time(), "api": api, "ready": ready})
                    changed = True
            if changed:
                with self.nginx_lock:
                    self.write_nginx()
                    docker("exec", self.name("nginx"), "nginx", "-s", "reload", check=False)

    def alerts_poller(self):
        seen = {}
        while not self.stop.wait(5):
            try:
                conn = http.client.HTTPConnection("127.0.0.1", self.prom_port, timeout=4)
                conn.request("GET", "/api/v1/alerts")
                data = json.loads(conn.getresponse().read())["data"]["alerts"]
                conn.close()
            except (OSError, ValueError, KeyError):
                continue
            now = time.time()
            for alert in data:
                key = (alert["labels"]["alertname"], alert["state"], alert.get("activeAt"))
                if key not in seen:
                    seen[key] = now
                    self.alerts.append({"t": now, "alert": key[0], "state": key[1], "activeAt": key[2],
                                        "labels": {k: v for k, v in alert["labels"].items() if k in ("queue", "job")}})

    def prom_instances(self):
        query = "count by (instance) (http_server_requests_milliseconds_count)"
        conn = http.client.HTTPConnection("127.0.0.1", self.prom_port, timeout=4)
        conn.request("GET", "/api/v1/query?query=" + urllib.parse.quote(query))
        result = json.loads(conn.getresponse().read())["data"]["result"]
        conn.close()
        return sorted(r["metric"].get("instance", "?") for r in result)

    # ---------------------------------------------------------------- HTTP (seeding, through the ingress)
    def request(self, method, path, token=None, body=None, key=None):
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
        key = secrets.token_hex(16) if token and method == "POST" else None
        for attempt in range(4):
            try:
                actual, payload = self.request(method, path, token, body, key)
            except (OSError, http.client.HTTPException):
                time.sleep(1 + attempt)
                continue
            if actual == status or (attempt > 0 and actual in also_after_retry):
                return payload
            raise RuntimeError(f"{method} {path}: expected {status}, got {actual}")
        raise RuntimeError(f"{method} {path}: no response after 4 attempts")

    def account(self, label):
        email = f"chaos-{label}@example.invalid"
        creds = {"email": email, "password": self.user_password}
        self.expect(201, "POST", "/auth/register", body={**creds, "displayName": f"Chaos {label}"}, also_after_retry=(409,))
        return {"email": email, "token": self.expect(200, "POST", "/auth/login", body=creds)["accessToken"]}

    def seed_org(self, index):
        people = [self.account(f"{index}-{n}") for n in range(self.args.per_org)]
        owner = people[0]["token"]
        org = self.expect(201, "POST", "/organizations", owner, {"name": f"Chaos {index}", "slug": f"chaos-{index}"})["id"]
        project = self.expect(201, "POST", "/projects", owner, {
            "organizationId": org, "name": f"Chaos {index}", "key": f"CH{index}", "visibility": "ORGANIZATION"})["id"]
        for person in people[1:]:
            self.expect(201, "POST", f"/organizations/{org}/members", owner, {"email": person["email"], "role": "MEMBER"})
        issues = [self.expect(201, "POST", "/issues", people[n % len(people)]["token"],
                              {"projectId": project, "title": f"Seeded {n}"})["id"] for n in range(self.args.issues)]
        return [{"token": p["token"], "project": project, "issues": issues} for p in people]

    def seed(self):
        with ThreadPoolExecutor(max_workers=4) as pool:
            per_org = list(pool.map(self.seed_org, range(self.args.orgs)))
        accounts = [org[i] for i in range(self.args.per_org) for org in per_org]
        data = os.path.join(self.args.out, "data")
        os.makedirs(data, exist_ok=True)
        with open(os.path.join(data, "accounts.json"), "w") as f:
            json.dump(accounts, f)
        self.settle(600)

    # ---------------------------------------------------------------- state
    def sql(self, query):
        return docker("exec", self.name("db"), "psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-U", "nexus", "-d", "nexus",
                      "-c", query, timeout=60)

    def queues_raw(self):
        # The published port changes when the broker container restarts (rabbitmq-kill).
        port = int(docker("port", self.name("rabbitmq"), "15672/tcp").rsplit(":", 1)[-1])
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=4)
        auth = base64.b64encode(f"nexus:{self.secret}".encode()).decode()
        try:
            conn.request("GET", "/api/queues", headers={"Authorization": f"Basic {auth}"})
            response = conn.getresponse()
            if response.status != 200:
                raise RuntimeError(f"rabbitmq management {response.status}")
            return json.loads(response.read())
        finally:
            conn.close()

    def backlog(self):
        outbox = self.sql("SELECT count(*) FILTER (WHERE published_at IS NULL AND dead_at IS NULL) || ',' || "
                          "count(*) FILTER (WHERE dead_at IS NOT NULL) FROM outbox_events")
        pending, dead = (int(x) for x in outbox.split(","))
        queues = self.queues_raw()
        depth = sum(q.get("messages_ready", 0) + q.get("messages_unacknowledged", 0)
                    for q in queues if not q["name"].endswith(".dlq"))
        dlq = sum(q.get("messages_ready", 0) for q in queues if q["name"].endswith(".dlq"))
        return {"outbox_pending": pending, "outbox_dead": dead, "queued": depth, "dlq": dlq}

    def settle(self, seconds=300):
        """Steady state before an experiment: both pods in the ingress, nothing in flight."""
        eventually(lambda: all(self.ready.values()), seconds=seconds, every=2)
        eventually(lambda: (b := self.backlog())["outbox_pending"] == 0 and b["queued"] == 0, seconds=seconds, every=2)

    def logs(self, role, since, until):
        out = subprocess.run(["docker", "logs", "--since", iso(since), "--until", iso(until), self.name(role)],
                             capture_output=True, text=True, timeout=60)
        found = Counter()
        for line in (out.stdout + out.stderr).splitlines():
            m = LOG_LINE.match(line)
            if m:
                message = EMAIL.sub("<email>", re.sub(r"[0-9a-f]{8}-[0-9a-f-]{27}", "<id>", m.group(3)))[:140]
                found[(m.group(1), m.group(2).rsplit(".", 1)[-1], message)] += 1
        return found


def iso(epoch):
    return time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(epoch)) + f".{int(epoch % 1 * 1000):03d}Z"


# -------------------------------------------------------------------- faults
def tools(lab, *command, net_of=None, detach=False, name=None, options=()):
    args = ["run", "--rm"] if not detach else ["run", "-d"]
    if name:
        args += ["--name", name]
    if net_of:
        args += ["--network", f"container:{lab.name(net_of)}", "--cap-add", "NET_ADMIN"]
    return docker(*args, *options, IMAGES["tools"], *command)


def netem(role, *spec):
    return (lambda lab: tools(lab, "tc", "qdisc", "add", "dev", "eth0", "root", "netem", *spec, net_of=role),
            lambda lab: tools(lab, "tc", "qdisc", "del", "dev", "eth0", "root", net_of=role))


def kill(role):
    return (lambda lab: docker("kill", lab.name(role)), lambda lab: docker("start", lab.name(role)))


def cpu_hog():
    def apply(lab):
        lab.started.append(lab.name("hog"))
        tools(lab, "sh", "-c", "for i in 1 2 3 4; do (while :; do :; done) & done; wait", detach=True,
              name=lab.name("hog"), options=("--cpuset-cpus", CPUSETS["api-1"]))
    return apply, lambda lab: docker("rm", "-f", lab.name("hog"))


def disk_fill():
    def apply(lab):
        docker("exec", lab.name("holder"), "sh", "-c", "dd if=/dev/zero of=/data/chaos-filler bs=1M 2>/dev/null; sync",
               check=False)
    return apply, lambda lab: docker("exec", lab.name("holder"), "rm", "-f", "/data/chaos-filler")


EXPERIMENTS = {
    "cpu-stress": ("4 busy loops on api-1's cores (a noisy neighbour)", *cpu_hog()),
    "api-kill": ("api-1 killed (SIGKILL), started again after the fault", *kill("api-1")),
    "worker-kill": ("the worker killed, started again after the fault", *kill("worker")),
    "rabbitmq-kill": ("RabbitMQ killed, started again after the fault", *kill("rabbitmq")),
    "redis-kill": ("Redis killed (no persistence), started again after the fault", *kill("redis")),
    "redis-blackhole": ("Redis drops every packet it sends (a hung Redis: TCP open, no answer)",
                        *netem("redis", "loss", "100%")),
    "db-latency": ("+20 ms on every packet Postgres sends", *netem("db", "delay", "20ms")),
    "db-packet-loss": ("Postgres drops 10 % of the packets it sends", *netem("db", "loss", "10%")),
    "disk-fill": ("Postgres' filesystem filled to 100 % (ENOSPC)", *disk_fill()),
}


# -------------------------------------------------------------------- one experiment
class LabNotClean(Exception):
    """A fault or old traffic may still be active, so nothing measured after it would mean anything."""


def remove_fault(lab, key):
    """Tries twice. If neither works, the lab can no longer be trusted: the run must stop."""
    remove = EXPERIMENTS[key][2]
    try:
        remove(lab)
    except Exception as first:  # noqa: BLE001 - tried once more below
        print(f"[{key}] the fault could not be removed, trying again: {first}", flush=True)
        try:
            remove(lab)
        except Exception as error:
            raise LabNotClean(f"the fault could not be removed: {error}") from error


def remove_traffic(k6):
    """`docker rm` is not enough: its answer does not prove that the container is gone."""
    try:
        docker("rm", "-f", k6, check=False)
        left = docker("ps", "-aq", "--filter", f"name=^/{k6}$")
    except Exception as error:
        raise LabNotClean(f"the traffic could not be removed: {error}") from error
    if left:
        raise LabNotClean("the traffic could not be removed")


def experiment(lab, key):
    a = lab.args
    description, apply, _ = EXPERIMENTS[key]
    out = os.path.join(a.out, key)
    os.makedirs(out, exist_ok=True)
    lab.settle()
    before = lab.backlog()
    restarts_before = int(docker("inspect", "-f", "{{.RestartCount}}", lab.name("db")))
    duration = a.steady_seconds + a.fault_seconds + a.observe_seconds
    k6 = lab.name("k6-" + key)
    lab.started.append(k6)
    samples, sampling = [], threading.Event()

    def sample_backlog():
        # The async pipeline's backlog every 2 s: outbox rows not yet published + queued messages.
        while not sampling.wait(2):
            try:
                b = lab.backlog()
                samples.append((time.time(), b["outbox_pending"] + b["queued"]))
            except Exception:  # noqa: BLE001 - the database or broker may be the fault
                samples.append((time.time(), None))
    sampler = threading.Thread(target=sample_backlog, daemon=True)
    # Whatever fails here, the next experiment must not start with this fault or this traffic.
    try:
        docker("run", "-d", "--name", k6, "--network", lab.prefix, "--cpuset-cpus", CPUSETS["edge"], "--memory", "512m",
               "-v", f"{HERE}:/scripts:ro", "-v", f"{os.path.join(a.out, 'data')}:/data:ro",
               "-e", f"VUS={a.vus}", "-e", f"DURATION={duration}s",
               IMAGES["k6"], "run", "--quiet", "--log-format", "raw", "/scripts/traffic.js")
        sampler.start()
        time.sleep(a.steady_seconds)
        fault_at = time.time()
        print(f"[{key}] fault: {description}", flush=True)
        try:
            apply(lab)   # even if it fails, it may have been applied
            applied_at = time.time()
            time.sleep(max(0, a.fault_seconds - (applied_at - fault_at)))
        finally:
            removed_at = time.time()
            remove_fault(lab, key)
            print(f"[{key}] fault removed", flush=True)
        while docker("inspect", "-f", "{{.State.Running}}", k6, check=False) == "true":
            time.sleep(2)
        sampling.set()
        sampler.join()
        logged = subprocess.run(["docker", "logs", k6], capture_output=True, text=True)
        raw = logged.stdout + logged.stderr  # k6 prints console.log on stderr
        with open(os.path.join(out, "k6.log"), "w") as f:
            f.write(raw)
    finally:
        sampling.set()
        remove_traffic(k6)   # if this fails too, the error is still a LabNotClean
    end = time.time()
    after = lab.backlog()
    result = analyse(lab, key, description, raw, fault_at, removed_at, samples, before, after, end)
    result["db_restarts"] = int(docker("inspect", "-f", "{{.RestartCount}}", lab.name("db"))) - restarts_before
    with open(os.path.join(out, "result.json"), "w") as f:
        json.dump(result, f, indent=2)
    return result


def analyse(lab, key, description, raw, fault_at, removed_at, samples, before, after, end):
    a = lab.args
    requests, acked = [], {"issue": [], "comment": []}
    for line in raw.splitlines():
        parts = line.split()
        if len(parts) == 5 and parts[0] == "R":
            requests.append((int(parts[1]) / 1000, parts[2], int(parts[3]), int(parts[4])))
        elif len(parts) == 3 and parts[0] == "ACK":
            acked[parts[1]].append(parts[2])
    ok = lambda r: 200 <= r[2] < 300  # noqa: E731
    steady = [r for r in requests if fault_at - a.steady_seconds + 5 <= r[0] < fault_at]
    fault = [r for r in requests if fault_at <= r[0] < removed_at]
    steady_p95 = percentile([r[3] for r in steady if ok(r)], .95) or 0
    slow = max(2 * steady_p95, steady_p95 + 50)
    seconds = {}
    for r in requests:
        s = int(r[0] - fault_at)
        seconds.setdefault(s, []).append(r)

    def healthy(s):
        rows = seconds.get(s, [])
        return rows and all(ok(r) for r in rows) and percentile([r[3] for r in rows], .95) <= slow

    after_seconds = range(int(removed_at - fault_at), int(end - fault_at) - 10)
    recovered = next((s for s in after_seconds if all(healthy(x) for x in range(s, s + 10))), None)
    # A second with NO response at all is bad too (every client was waiting).
    bad = [s for s in range(0, int(end - fault_at) - 1) if not healthy(s)]
    kinds = Counter(("no_response" if r[2] == 0 else str(r[2])) for r in requests
                    if fault_at <= r[0] < end and not ok(r))
    # Integrity: every acknowledged write is in the database.
    missing = {}
    for kind, table in (("issue", "issues"), ("comment", "issue_comments")):
        ids = acked[kind]
        if ids:
            found = int(lab.sql(f"SELECT count(*) FROM {table} WHERE id IN ({','.join(repr(i) for i in ids)})"))
            missing[kind] = len(set(ids)) - found
    logs = Counter()
    for role in (*APIS, "worker"):
        for (level, logger, message), n in lab.logs(role, fault_at - 1, end).items():
            logs[(role, level, logger, message)] += n
    timeline = []
    for s in range(-10, int(end - fault_at)):
        rows = seconds.get(s, [])
        timeline.append({"s": s, "requests": len(rows), "failed": sum(not ok(r) for r in rows),
                         "p95_ms": percentile([r[3] for r in rows], .95)})
    rel = lambda t: None if t is None else round(t - fault_at, 1)  # noqa: E731
    # Backlog: with traffic running it is never exactly 0, so "drained" = back to the steady level.
    steady_backlog = [v for t, v in samples if t < fault_at and v is not None]
    level = max(steady_backlog, default=0)
    peak = max((v for t, v in samples if t >= fault_at and v is not None), default=None)
    drained = next((t for t, v in samples if t >= removed_at and v is not None and v <= max(level, 5)), None)
    return {
        "experiment": key, "fault": description,
        "fault_seconds": round(removed_at - fault_at, 1),
        "steady": {"rps": round(len(steady) / max(1, a.steady_seconds - 5), 1),
                   "failed": sum(not ok(r) for r in steady),
                   "p95_ms": steady_p95, "p99_ms": percentile([r[3] for r in steady], .99)},
        "during_fault": {"requests": len(fault), "failed": sum(not ok(r) for r in fault),
                         "ok_rps": round(sum(ok(r) for r in fault) / max(1, removed_at - fault_at), 1),
                         "p50_ms": percentile([r[3] for r in fault], .5),
                         "p95_ms": percentile([r[3] for r in fault], .95),
                         "p99_ms": percentile([r[3] for r in fault], .99),
                         "max_ms": max((r[3] for r in fault), default=None)},
        "failures_by_kind": dict(kinds),
        "first_bad_second": bad[0] if bad else None,
        "last_bad_second": bad[-1] if bad else None,
        "recovered_after_removal_s": None if recovered is None else recovered - int(removed_at - fault_at),
        "backlog": {"steady_max": level, "peak": peak,
                    "unreadable_samples": sum(v is None for t, v in samples if t >= fault_at)},
        "drained_after_removal_s": None if drained is None else round(drained - removed_at, 1),
        "integrity": {"acked_issues": len(acked["issue"]), "acked_comments": len(acked["comment"]),
                      "missing": missing, "outbox_dead_new": after["outbox_dead"] - before["outbox_dead"],
                      "dlq_new": after["dlq"] - before["dlq"], "outbox_pending_at_end": after["outbox_pending"]},
        "readiness": [{"s": rel(t["t"]), "api": t["api"], "ready": t["ready"]}
                      for t in lab.transitions if fault_at - 1 <= t["t"] <= end],
        "alerts": [{"s": rel(x["t"]), "alert": x["alert"], "state": x["state"], **x["labels"]}
                   for x in lab.alerts if fault_at - 1 <= x["t"] <= end],
        "logs": [{"role": r, "level": lv, "logger": lg, "message": m, "count": n}
                 for (r, lv, lg, m), n in logs.most_common(12)],
        "timeline": timeline,
    }


# -------------------------------------------------------------------- report
def render(results, env):
    lines = ["# Chaos lab results (ROADMAP 13.3)", "", "## Environment", "", "```json",
             json.dumps(env, indent=2), "```", "",
             "## Summary", "",
             "| experiment | failed during fault | failures after removal | p99 during fault | recovered after removal | backlog steady / peak | drained after removal | acked writes missing | dead / DLQ |",
             "|---|---|---|---|---|---|---|---|---|"]
    for r in results:
        d, i = r["during_fault"], r["integrity"]
        total = sum(r["failures_by_kind"].values())
        lines.append(f"| {r['experiment']} | {d['failed']} / {d['requests']} | {total - d['failed']} | {d['p99_ms']} ms | "
                     f"{fmt(r['recovered_after_removal_s'])} | {r['backlog']['steady_max']} / {r['backlog']['peak']} | "
                     f"{fmt(r['drained_after_removal_s'])} | "
                     f"{sum(i['missing'].values())} | {i['outbox_dead_new']} / {i['dlq_new']} |")
    for r in results:
        lines += ["", f"## {r['experiment']}", "", f"**Fault:** {r['fault']} ({r['fault_seconds']} s).", "",
                  "```json", json.dumps({k: r[k] for k in ("steady", "during_fault", "failures_by_kind", "backlog",
                                                           "first_bad_second", "last_bad_second", "integrity",
                                                           "db_restarts")}, indent=2), "```", "",
                  "**Readiness:** " + (", ".join(f"{t['api']} {'ready' if t['ready'] else 'NOT ready'} at {t['s']} s"
                                                  for t in r["readiness"]) or "no change"), "",
                  "**Alerts:** " + (", ".join(f"{x['alert']} {x['state']} at {x['s']} s" for x in r["alerts"]) or "none"),
                  "", "**WARN/ERROR logs (top):**", ""]
        lines += [f"- {x['role']} {x['level']} `{x['logger']}` x{x['count']}: {x['message']}" for x in r["logs"]] or ["- none"]
        lines += ["", "**Timeline** (second from fault: requests / failed / p95 ms):", "", "```"]
        lines += [" ".join(f"{t['s']}:{t['requests']}/{t['failed']}/{t['p95_ms']}" for t in r["timeline"][i:i + 8])
                  for i in range(0, len(r["timeline"]), 8)]
        lines.append("```")
    return "\n".join(lines) + "\n"


def fmt(seconds):
    return "not recovered" if seconds is None else f"{seconds} s"


def run(lab, chosen, results, env):
    """Runs the experiments. The report is written after each one, so stopping early keeps it."""
    for position, key in enumerate(chosen):
        try:
            results.append(experiment(lab, key))
        except LabNotClean as error:
            print(f"[{key}] FAILED, stopping: {error}", flush=True)
            results.append({"experiment": key, "error": str(error)})
            results.extend({"experiment": k, "error": f"not run: {key} may have left its fault or traffic active"}
                           for k in chosen[position + 1:])
            write_report(lab.args.out, results, env)
            return
        except Exception as error:  # noqa: BLE001 - record the failure and continue with the others
            print(f"[{key}] FAILED: {error}", flush=True)
            results.append({"experiment": key, "error": str(error)})
        write_report(lab.args.out, results, env)


def write_report(out, results, env):
    report = render([r for r in results if "error" not in r], env)
    failures = [r for r in results if "error" in r]
    if failures:
        report += "\n## Failed experiments\n\n" + "\n".join(
            f"- {r['experiment']}: {r['error']}" for r in failures) + "\n"
    with open(os.path.join(out, "report.md"), "w") as f:
        f.write(report)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--image", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--only", default=",".join(EXPERIMENTS), help="comma-separated: " + ", ".join(EXPERIMENTS))
    p.add_argument("--vus", type=int, default=40)
    p.add_argument("--steady-seconds", type=int, default=30)
    p.add_argument("--fault-seconds", type=int, default=60)
    p.add_argument("--observe-seconds", type=int, default=120)
    p.add_argument("--orgs", type=int, default=5)
    p.add_argument("--per-org", type=int, default=10)
    p.add_argument("--issues", type=int, default=100)
    p.add_argument("--pg-disk", default="512m", help="size of Postgres' filesystem (disk-fill)")
    p.add_argument("--env", action="append", default=[], help="extra api/worker env KEY=VALUE")
    p.add_argument("--keep", action="store_true", help="leave the lab running (debugging)")
    p.add_argument("--connect-timeout", type=int, default=ingress_connect_timeout(),
                   help="the ingress' connect timeout in s (default: infrastructure/kubernetes/base/ingress.yaml)")
    a = p.parse_args()
    chosen = [x.strip() for x in a.only.split(",") if x.strip()]
    unknown = [x for x in chosen if x not in EXPERIMENTS]
    if unknown:
        p.error(f"unknown experiment(s): {', '.join(unknown)}")
    if os.path.exists(a.out):
        sys.exit(f"{a.out} exists: results are never overwritten")
    a.out = os.path.abspath(a.out)
    os.makedirs(a.out)
    lab = Lab(a)
    results = []
    try:
        lab.setup()
        threading.Thread(target=lab.endpoints_controller, daemon=True).start()
        threading.Thread(target=lab.alerts_poller, daemon=True).start()
        lab.seed()
        env = {"image": a.image, "image_id": docker("image", "inspect", "-f", "{{.Id}}", a.image),
               "cpusets": CPUSETS, "api": "2 x (2 CPU, 1 GiB)", "vus": a.vus, "think_s": "0.3-0.5",
               "steady_s": a.steady_seconds, "fault_s": a.fault_seconds, "observe_s": a.observe_seconds,
               "pg_disk": a.pg_disk, "overrides": a.env, "images": IMAGES,
               "ingress_connect_timeout_s": a.connect_timeout,
               # Detection depends on Prometheus telling the pods apart (one series per instance).
               "metric_instances": lab.prom_instances()}
        run(lab, chosen, results, env)
        print(open(os.path.join(a.out, "report.md")).read())
        if any("error" in r for r in results):
            raise SystemExit(1)
    finally:
        lab.teardown()


if __name__ == "__main__":
    main()
