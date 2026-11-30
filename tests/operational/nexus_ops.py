#!/usr/bin/env python3
"""Run Nexus performance, recovery and soak tests against disposable Docker containers."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from dataclasses import dataclass
import http.client
import json
import math
from pathlib import Path
import secrets
import select
import shutil
import signal
import subprocess
import sys
import time
import uuid


def docker(*args, timeout=60):
    result = subprocess.run(["docker", *args], text=True, capture_output=True, timeout=timeout)
    if result.returncode:
        raise RuntimeError(f"docker {args[0]}: {result.stderr.strip()}")
    return result.stdout.strip()


def eventually(check, seconds=90, interval=.5):
    deadline = time.monotonic() + seconds
    last = None
    while time.monotonic() < deadline:
        try:
            if result := check():
                return result
        except (OSError, http.client.HTTPException, RuntimeError) as exc:
            last = str(exc)
        time.sleep(interval)
    raise RuntimeError(f"condition timed out after {seconds}s ({last})")


@dataclass
class Account:
    id: str
    email: str
    token: str
    refresh: str


class Http:
    def __init__(self, port, timeout=12):
        self.conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)

    def call(self, method, path, token=None, body=None, key=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if key:
            headers["Idempotency-Key"] = key
        payload = None if body is None else json.dumps(body, separators=(",", ":"))
        self.conn.request(method, path, payload, headers)
        response = self.conn.getresponse()
        raw = response.read()
        content_type = response.getheader("Content-Type", "")
        parsed = json.loads(raw) if raw and "json" in content_type else None
        return response.status, parsed, response.getheader("Idempotent-Replayed")

    def close(self):
        self.conn.close()


class Lab:
    def __init__(self, args, stream):
        self.args = args
        self.stream = stream
        self.prefix = "nxops-" + secrets.token_hex(5)
        self.names = {role: f"{self.prefix}-{role}" for role in ("db", "rabbit", "redis", "mail", "api", "worker")}
        self.containers = []
        self.password = secrets.token_hex(20)
        self.user_password = "Local-ops-" + secrets.token_hex(12)
        self.jwt = secrets.token_hex(32)
        self.port = None
        self.users = []
        self.project_path = None

    def emit(self, event, **values):
        record = {"event": event, "at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), **values}
        print(json.dumps(record, sort_keys=True), file=self.stream, flush=True)
        print(json.dumps(record, sort_keys=True), flush=True)

    def start(self, role, *options):
        name = self.names[role]
        self.containers.append(name)
        docker("run", "-d", "--name", name, "--network", self.prefix, *options, timeout=150)

    def setup(self):
        docker("network", "create", self.prefix)
        self.emit("starting", prefix=self.prefix, scope=self.args.only)
        self.start("db", "-e", "POSTGRES_DB=nexus", "-e", "POSTGRES_USER=nexus",
                   "-e", f"POSTGRES_PASSWORD={self.password}", "pgvector/pgvector:0.8.1-pg16")
        self.start("rabbit", "-p", "127.0.0.1::15672", "-e", "RABBITMQ_DEFAULT_USER=nexus",
                   "-e", f"RABBITMQ_DEFAULT_PASS={self.password}", "rabbitmq:4.1.4-management-alpine")
        self.start("redis", "redis:7-alpine")
        self.start("mail", "axllent/mailpit:v1.34.0")
        eventually(lambda: docker("exec", self.names["db"], "pg_isready", "-U", "nexus"))
        eventually(lambda: docker("exec", self.names["rabbit"], "rabbitmq-diagnostics", "-q", "check_running"))
        common = (
            "-e", "SPRING_PROFILES_ACTIVE=staging",
            "-e", "NEXUS_ALLOW_UNPROTECTED_DATA_STORES=true",  # throwaway containers (ADR-072)
            "-e", f"SPRING_DATASOURCE_URL=jdbc:postgresql://{self.names['db']}:5432/nexus",
            "-e", "SPRING_DATASOURCE_USERNAME=nexus", "-e", f"SPRING_DATASOURCE_PASSWORD={self.password}",
            "-e", f"NEXUS_JWT_SECRET={self.jwt}", "-e", f"NEXUS_MAIL_HOST={self.names['mail']}",
            "-e", f"NEXUS_RABBIT_HOST={self.names['rabbit']}", "-e", "NEXUS_RABBIT_USER=nexus",
            "-e", f"NEXUS_RABBIT_PASSWORD={self.password}", "-e", f"NEXUS_REDIS_HOST={self.names['redis']}",
            "-e", "NEXUS_REALTIME_FANOUT=redis", "-e", "NEXUS_MESSAGING_ENABLED=true",
            "-e", "NEXUS_SECURITY_RATE_LIMIT_ENABLED=false",
            "-e", "JAVA_TOOL_OPTIONS=-Xms128m -Xmx512m -Xlog:gc:file=/tmp/nexus-gc.log",
        )
        self.start("api", "-p", "127.0.0.1::8080", *common, "-e", "NEXUS_RUNTIME_ROLES=api", self.args.image)
        self.port = int(docker("port", self.names["api"], "8080/tcp").rsplit(":", 1)[-1])
        self.rabbit_port = int(docker("port", self.names["rabbit"], "15672/tcp").rsplit(":", 1)[-1])
        eventually(lambda: self.health()["readiness"] == 200)
        self.start("worker", *common, "-e", "NEXUS_RUNTIME_ROLES=worker", self.args.image)
        eventually(lambda: any(q.get("consumers", 0) for q in self.rabbit()), seconds=120)
        host = json.loads(docker("info", "--format", "{{json .}}"))
        self.emit("environment", revision=self.args.revision, image_id=docker("image", "inspect", self.args.image,
                  "--format", "{{.Id}}"), docker_cpu=host["NCPU"], docker_memory_bytes=host["MemTotal"],
                  docker_arch=host["Architecture"], accounts=self.args.users, heap_max_mib=512,
                  roles=["api", "worker"], database_pool_size_per_process=10,
                  auth_ip_limits=False, normal_user_tenant_limits=True, tracing_sampling=1.0)
        self.seed()

    def request(self, method, path, token=None, body=None, key=None, timeout=12):
        client = Http(self.port, timeout)
        try:
            return client.call(method, path, token, body, key)
        finally:
            client.close()

    def expect(self, status, method, path, token=None, body=None, key=None):
        actual, payload, _ = self.request(method, path, token, body, key)
        if actual != status:
            raise RuntimeError(f"{method} {path}: expected {status}, got {actual} ({payload})")
        return payload

    def account(self, number):
        email = f"ops-{number}@example.invalid"
        credentials = {"email": email, "password": self.user_password}
        user = self.expect(201, "POST", "/auth/register", body=dict(credentials, displayName=f"Ops {number}"))
        session = self.expect(200, "POST", "/auth/login", body=credentials)
        return Account(user["id"], email, session["accessToken"], session["refreshToken"])

    def seed(self):
        self.owner = self.account("owner")
        owner = self.owner.token
        self.org = self.expect(201, "POST", "/organizations", owner, {"name": "Ops", "slug": "ops"})["id"]
        self.members_path = f"/organizations/{self.org}/members"
        project = self.expect(201, "POST", "/projects", owner, {
            "organizationId": self.org, "name": "Ops", "key": "OPS", "visibility": "ORGANIZATION"})["id"]
        self.project = project
        self.project_path = f"/projects/{project}"
        with ThreadPoolExecutor(max_workers=4) as executor:
            self.users = list(executor.map(self.account, range(self.args.users)))
        for user in self.users:
            self.expect(201, "POST", self.members_path, owner, {"email": user.email, "role": "MEMBER"})
            if len(self.users) > 100:
                time.sleep(.022)
        self.actor = self.users[0]
        self.permission_actor = self.account("permissions")
        self.expect(201, "POST", self.members_path, owner, {"email": self.permission_actor.email, "role": "MEMBER"})
        self.expect(201, "POST", self.project_path + "/automations", owner, {
            "name": "Ops delivery marker", "trigger": "INCIDENT_OPENED", "note": "Event delivered once"})
        for i in range(30):
            self.expect(201, "POST", "/issues", owner, {"projectId": project, "title": f"Seed {i}"})
        self.drain()
        self.emit("seed_complete", counters=self.counters())

    def refresh(self):
        def rotate(account):
            session = self.expect(200, "POST", "/auth/refresh", body={"refreshToken": account.refresh})
            account.token, account.refresh = session["accessToken"], session["refreshToken"]
        with ThreadPoolExecutor(max_workers=4) as executor:
            list(executor.map(rotate, [*self.users, self.owner, self.permission_actor]))

    def sql(self, query):
        return docker("exec", self.names["db"], "psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-U", "nexus", "-d",
                      "nexus", "-c", query, timeout=15)

    def health(self):
        def check(name):
            try:
                return self.request("GET", f"/actuator/health/{name}", timeout=5)[0]
            except (OSError, http.client.HTTPException):
                return "transport_error"
        return {name: check(name) for name in ("liveness", "readiness")}

    def start_rabbit(self):
        docker("start", self.names["rabbit"])
        self.rabbit_port = int(docker("port", self.names["rabbit"], "15672/tcp").rsplit(":", 1)[-1])

    def rabbit(self):
        import base64
        credentials = base64.b64encode(f"nexus:{self.password}".encode()).decode()
        conn = http.client.HTTPConnection("127.0.0.1", self.rabbit_port, timeout=4)
        try:
            conn.request("GET", "/api/queues", headers={"Authorization": f"Basic {credentials}"})
            response = conn.getresponse()
            if response.status != 200:
                raise RuntimeError(f"RabbitMQ management returned {response.status}")
            return json.loads(response.read())
        finally:
            conn.close()

    def counters(self):
        return json.loads(self.sql("""SELECT json_build_object(
          'pending', count(*) FILTER (WHERE published_at IS NULL AND dead_at IS NULL),
          'published',count(*) FILTER (WHERE published_at IS NOT NULL),
          'dead',count(*) FILTER (WHERE dead_at IS NOT NULL),
          'issues',(SELECT count(*) FROM issues),
          'incidents',(SELECT count(*) FROM incidents),
          'processed',(SELECT count(*) FROM processed_events),
          'notifications_consumed',(SELECT count(*) FROM processed_events WHERE consumer='NotificationConsumer'),
          'automation_runs',(SELECT count(*) FROM automation_runs),
          'idempotency',(SELECT count(*) FROM idempotency_keys),
          'db_connections',(SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid()),
          'db_active',(SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND state='active'
              AND pid<>pg_backend_pid()),
          'db_bytes',pg_database_size(current_database())) FROM outbox_events"""))

    def queues(self):
        return {q["name"]: {"ready": q.get("messages_ready", 0), "unacked": q.get("messages_unacknowledged", 0),
                            "consumers": q.get("consumers", 0)} for q in self.rabbit()}

    def drain(self, seconds=90):
        begin = time.monotonic()
        eventually(lambda: self.counters()["pending"] == 0 and all(
            q["ready"] + q["unacked"] == 0 for q in self.queues().values()), seconds)
        return round(time.monotonic() - begin, 2)

    def usage(self):
        names = [self.names[r] for r in ("api", "worker", "db", "rabbit", "redis")]
        result = docker("stats", "--no-stream", "--format", "{{json .}}", *names, timeout=15)
        stats = {entry["Name"].removeprefix(self.prefix + "-"): {
            "memory": entry["MemUsage"].split("/")[0].strip(), "cpu": entry["CPUPerc"], "pids": entry["PIDs"]}
                 for entry in map(json.loads, result.splitlines())}
        for role in ("api", "worker"):
            snapshot = docker("exec", self.names[role], "sh", "-c",
                              'tail -n 100 /tmp/nexus-gc.log | grep -- "->" | tail -n 1; '
                              'grep -E "^(Threads|VmRSS):" /proc/1/status; '
                              'find /proc/1/fd -mindepth 1 -maxdepth 1 | wc -l')
            lines = snapshot.splitlines()
            if lines and "->" in lines[0]:
                stats[role]["last_gc"] = lines.pop(0)
            stats[role]["process"] = lines
        return stats

    def sample(self, event, *, resources=True, **extra):
        return self.emit(event, counters=self.counters(), queues=self.queues(),
                         resources=self.usage() if resources else None, **extra)

    def cleanup(self):
        for name in reversed(self.containers):
            try:
                docker("rm", "-f", "-v", name)
            except RuntimeError as exc:
                print(exc, file=sys.stderr)
        try:
            docker("network", "rm", self.prefix)
        except RuntimeError as exc:
            print(exc, file=sys.stderr)


def percentile(sorted_values, q):
    return round(sorted_values[math.ceil(len(sorted_values) * q) - 1], 2) if sorted_values else None


def distribution(values):
    values = sorted(values)
    return {f"p{q}": percentile(values, q / 100) for q in (50, 95, 99)} | {
        "max": round(values[-1], 2) if values else None}


def workload(lab, clients, seconds, label, write_every=10, target_rps=None):
    from threading import Barrier
    barrier = Barrier(clients + 1)
    start = time.monotonic() + 1
    end = start + seconds

    def run(index):
        account = lab.users[index % len(lab.users)]
        client = Http(lab.port)
        status_counts = Counter()
        latencies = {"read": [], "write": [], "success": [], "all": []}
        number = index
        try:
            barrier.wait(timeout=15)
            next_request = start + (index / target_rps if target_rps else 0)
            while max(time.monotonic(), next_request) < end:
                delay = next_request - time.monotonic()
                if delay > 0:
                    time.sleep(delay)
                write = number % write_every == 0
                started = time.monotonic()
                try:
                    if write:
                        key = f"{label}-{index}-{number}"
                        status, _, _ = client.call("POST", "/issues", account.token, {
                            "projectId": lab.project, "title": key}, key)
                    else:
                        status, _, _ = client.call("GET", lab.project_path + "/issues?limit=20", account.token)
                except (OSError, http.client.HTTPException):
                    client.close()
                    status = "transport_error"
                elapsed = (time.monotonic() - started) * 1000
                status_counts[f"{'write' if write else 'read'}:{status}"] += 1
                latencies["all"].append(elapsed)
                if status == (201 if write else 200):
                    latencies["success"].append(elapsed)
                    latencies["write" if write else "read"].append(elapsed)
                number += 1
                if target_rps:
                    next_request = max(next_request + clients / target_rps, time.monotonic())
        finally:
            client.close()
        return status_counts, latencies

    with ThreadPoolExecutor(max_workers=clients) as executor:
        workers = [executor.submit(run, index) for index in range(clients)]
        barrier.wait(timeout=15)
        results = [future.result() for future in workers]
    duration = time.monotonic() - start
    counts = sum((counts for counts, _ in results), Counter())
    latency = {kind: distribution([ms for _, sample in results for ms in sample[kind]])
               for kind in ("read", "write", "success", "all")}
    ok = counts["read:200"] + counts["write:201"]
    return {"clients": clients, "seconds": round(duration, 2), "statuses": dict(counts),
            "success_per_sec": round(ok / duration, 2), "success_per_min": round(ok * 60 / duration),
            "success_pct": round(100 * ok / max(counts.total(), 1), 3), "latency_ms": latency}


def performance(lab):
    workload(lab, 8, min(10, lab.args.stage_seconds), "warmup")
    lab.drain()
    stages = [("closed", clients, None) for clients in lab.args.steps]
    stages += [("paced", clients, clients * lab.args.requests_per_client) for clients in lab.args.paced_steps]
    for mode, clients, target in stages:
        before = lab.counters()
        begin = time.monotonic()
        row = workload(lab, clients, lab.args.stage_seconds, f"perf-{mode}-{clients}", target_rps=target)
        at_end = lab.counters()
        time_to_drain = lab.drain(seconds=180)
        after = lab.counters()
        elapsed = time.monotonic() - begin
        writes = row["statuses"].get("write:201", 0)
        persisted = after["issues"] - before["issues"]
        published = after["published"] - before["published"]
        p95 = row["latency_ms"]["success"]["p95"]
        p99 = row["latency_ms"]["success"]["p99"]
        lab.sample("performance", **row, mode=mode, target_rps=target,
                   identities=min(clients, len(lab.users)), database_writes=persisted, successful_writes=writes,
                   published=published, publish_per_second_during_load=round(
                       (at_end["published"] - before["published"]) / row["seconds"], 2),
                   publish_per_second_including_drain=round(published / elapsed, 2),
                   backlog_at_end=at_end["pending"], drain_seconds=time_to_drain,
                   slo_met=row["success_pct"] >= 99.9 and p95 is not None and p95 <= 250 and p99 <= 500
                   and time_to_drain <= 30 and persisted == writes == published and after["dead"] == before["dead"])


def event_drain(lab):
    worker = lab.names["worker"]
    count = lab.args.event_burst
    before = lab.counters()
    docker("pause", worker)
    try:
        def issue(i):
            key = f"event-burst-{i}"
            actor = lab.users[i % len(lab.users)]
            return lab.expect(201, "POST", "/issues", actor.token, {"projectId": lab.project, "title": key}, key)["id"]

        with ThreadPoolExecutor(max_workers=min(12, len(lab.users))) as executor:
            list(executor.map(issue, range(count)))
        queued = lab.counters()
        assert queued["pending"] - before["pending"] == count, (before, queued)
    finally:
        begin = time.monotonic()
        docker("unpause", worker)
    eventually(lambda: (counts := lab.counters())["notifications_consumed"] - before["notifications_consumed"]
               >= count and counts["pending"] == 0, seconds=180)
    elapsed = time.monotonic() - begin
    after = lab.counters()
    assert after["published"] - before["published"] == count
    assert after["dead"] == before["dead"]
    lab.sample("event_burst", accepted=count, duration_seconds=round(elapsed, 2),
               published=after["published"] - before["published"],
               consumed=after["notifications_consumed"] - before["notifications_consumed"],
               events_per_second=round(count / elapsed, 2))


@contextmanager
def hold_table(lab, table):
    assert table in {"incidents", "incident_timeline", "notifications"}
    with subprocess.Popen(
        ["docker", "exec", "-i", lab.names["db"], "psql", "-XAtq", "-U", "nexus", "-d", "nexus",
         "-v", "ON_ERROR_STOP=1"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True
    ) as process:
        try:
            process.stdin.write(f"BEGIN; LOCK TABLE {table} IN SHARE MODE; SELECT 'locked';\n")
            process.stdin.flush()
            ready, _, _ = select.select([process.stdout], [], [], 10)
            if not ready or process.stdout.readline().strip() != "locked":
                raise RuntimeError(f"could not hold the lock for {table}")
            yield
        finally:
            if process.poll() is None:
                try:
                    process.stdin.close()
                except BrokenPipeError:
                    pass
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=5)


def waiting_insert(lab, table):
    assert table in {"incidents", "incident_timeline", "notifications"}
    return lab.sql(f"""SELECT EXISTS (SELECT 1 FROM pg_stat_activity
        WHERE wait_event_type='Lock' AND query ILIKE '%INSERT INTO {table} (%')""") == "t"


def issue_recovered(lab, issue_id):
    uuid.UUID(issue_id)
    return lab.sql(f"""SELECT count(*) FROM outbox_events e JOIN processed_events p ON e.id=p.event_id
        WHERE e.event_type='IssueCreated' AND e.payload->>'issueId'='{issue_id}' AND e.published_at IS NOT NULL
          AND p.consumer='NotificationConsumer'""") == "1"


def incident(lab, key, timeout=12):
    status, data, replayed = lab.request("POST", lab.project_path + "/incidents", lab.actor.token,
                                        {"title": key}, key, timeout=timeout)
    return status, (data or {}).get("id"), replayed


def delivery(lab, incident_id):
    # Use the ledger, the persistent worker effect and the run, not just an HTTP success.
    uuid.UUID(incident_id)
    return json.loads(lab.sql(f"""SELECT json_build_object(
        'outbox_published', (SELECT count(*) FROM outbox_events WHERE event_type='IncidentOpened'
            AND payload->>'incidentId'='{incident_id}' AND published_at IS NOT NULL),
        'outbox_dead', (SELECT count(*) FROM outbox_events WHERE payload->>'incidentId'='{incident_id}'
            AND dead_at IS NOT NULL),
        'notes', (SELECT count(*) FROM incident_timeline WHERE incident_id='{incident_id}' AND kind='NOTE'),
        'runs', (SELECT count(*) FROM automation_runs WHERE incident_id='{incident_id}' AND outcome='DONE'))"""))


def recovered(lab, label, ids, start):
    def done():
        results = [delivery(lab, value) for value in ids]
        return results if all(row["outbox_published"] == row["notes"] == row["runs"] == 1 for row in results) else None
    results = eventually(done, seconds=120)
    assert all(row["outbox_dead"] == 0 for row in results), results
    lab.drain()
    lab.sample("fault_recovered", component=label, recovery_seconds=round(time.monotonic() - start, 2),
               verified_incidents=len(ids), results=results)


def rabbit_in_flight(lab, issue_id):
    uuid.UUID(issue_id)
    recipient = lab.users[1]
    uuid.UUID(recipient.id)
    rabbit = lab.names["rabbit"]
    ready = lab.expect(200, "GET", f"/issues/{issue_id}", lab.actor.token)
    with hold_table(lab, "notifications"):
        lab.expect(200, "PUT", f"/issues/{issue_id}/assignee", lab.actor.token,
                   {"assigneeId": recipient.id, "expectedVersion": ready["version"]}, "rabbit-assignee")
        eventually(lambda: waiting_insert(lab, "notifications"), seconds=20)
        lab.emit("in_flight_confirmed", component="rabbit", operation="unacknowledged notification")
        docker("kill", rabbit)
    start = time.monotonic()
    lab.start_rabbit()
    eventually(lambda: any(q.get("consumers", 0) for q in lab.rabbit()), seconds=120)
    drained = lab.drain(seconds=120)
    assert lab.sql(f"""SELECT count(*) FROM notifications WHERE issue_id='{issue_id}'
        AND recipient_id='{recipient.id}' AND type='ISSUE_ASSIGNED'""") == "1"
    assert lab.sql(f"""SELECT count(*) FROM outbox_events e JOIN processed_events p ON e.id=p.event_id
        WHERE e.event_type='IssueAssigned' AND e.payload->>'issueId'='{issue_id}'
          AND p.consumer='NotificationConsumer'""") == "1"
    lab.sample("fault_recovered", component="rabbit_in_flight", recovery_seconds=round(time.monotonic() - start, 2),
               drain_seconds=drained, notifications=1, processed=1)


def rabbit_recovery(lab):
    rabbit = lab.names["rabbit"]
    keys = [f"rabbit-restart-{i}" for i in range(5)]
    accepted = {}
    outage_statuses = Counter()
    waits_during_outage = {}
    docker("stop", "-t", "1", rabbit)
    try:
        for key in keys:
            try:
                status, incident_id, _ = incident(lab, key, timeout=6)
                outage_statuses[str(status)] += 1
                if status == 201:
                    accepted[key] = incident_id
            except (OSError, http.client.HTTPException):
                outage_statuses["transport_error"] += 1
                waits_during_outage = json.loads(lab.sql("""SELECT COALESCE(json_object_agg(wait, n),'{}')
                    FROM (SELECT concat_ws(':',wait_event_type,wait_event) AS wait, count(*) AS n
                          FROM pg_stat_activity WHERE state='active' AND pid<>pg_backend_pid()
                          GROUP BY 1) stats"""))
        issue_key = "rabbit-issue"
        issue_payload = {"projectId": lab.project, "title": "Rabbit delivery marker"}
        try:
            issue_status, result, _ = lab.request("POST", "/issues", lab.actor.token, issue_payload, issue_key)
            issue_id = result["id"] if issue_status == 201 else None
        except (OSError, http.client.HTTPException):
            issue_status, issue_id = "transport_error", None
        lab.emit("fault_observed", component="rabbit", health=lab.health(), counters=lab.counters(),
                 incident_statuses=dict(outage_statuses), issue_status=issue_status, db_waits=waits_during_outage)
    finally:
        start = time.monotonic()
        lab.start_rabbit()

    ids = []
    for key in keys:
        def reissue():
            status, value, replay = incident(lab, key)
            return (value, replay) if status == 201 else None
        actual, replay = eventually(reissue, seconds=90)
        if key in accepted:
            assert (actual, replay) == (accepted[key], "true"), (actual, replay)
        ids.append(actual)
    issue_status, result, replay = eventually(lambda: result if (result := lab.request(
        "POST", "/issues", lab.actor.token, issue_payload, issue_key))[0] == 201 else None, seconds=90)
    if issue_id:
        assert (result["id"], replay) == (issue_id, "true")
    issue_id = result["id"]
    eventually(lambda: issue_recovered(lab, issue_id), seconds=120)
    recovered(lab, "rabbit", ids, start)
    rabbit_in_flight(lab, issue_id)


def worker_recovery(lab):
    worker = lab.names["worker"]
    docker("pause", worker)
    worker_paused = True
    try:
        status, value, _ = incident(lab, "worker-kill")
        assert status == 201
        with hold_table(lab, "incident_timeline"):
            docker("unpause", worker)
            worker_paused = False
            eventually(lambda: waiting_insert(lab, "incident_timeline"), seconds=25)
            lab.emit("in_flight_confirmed", component="worker", operation="insert automation note")
            docker("kill", worker)
    finally:
        if worker_paused:
            docker("unpause", worker)
    try:
        ids = [value]
        for i in range(4):
            status, value, _ = incident(lab, f"worker-off-{i}")
            assert status == 201
            ids.append(value)
        lab.emit("fault_observed", component="worker", health=lab.health(), counters=lab.counters())
    finally:
        start = time.monotonic()
        docker("start", worker)
    recovered(lab, "worker", ids, start)


def postgres_recovery(lab):
    status, committed, _ = incident(lab, "db-before-stop")
    assert status == 201
    db = lab.names["db"]
    with ThreadPoolExecutor(max_workers=1) as executor:
        with hold_table(lab, "incidents"):
            pending = executor.submit(incident, lab, "db-in-flight")
            eventually(lambda: waiting_insert(lab, "incidents"), seconds=10)
            lab.emit("in_flight_confirmed", component="postgres", operation="insert incident in HTTP transaction")
            docker("kill", db)
        try:
            interrupted = pending.result(timeout=14)[0]
        except (OSError, http.client.HTTPException):
            interrupted = "transport_error"
        try:
            started = time.monotonic()
            try:
                down_status, _, _ = incident(lab, "db-during-stop")
            except (OSError, http.client.HTTPException):
                down_status = "transport_error"
            lab.emit("fault_observed", component="postgres", health=lab.health(), request_status=down_status,
                     interrupted_status=interrupted, request_seconds=round(time.monotonic() - started, 2))
            assert down_status == "transport_error" or down_status >= 500, down_status
            assert interrupted == "transport_error" or interrupted >= 500, interrupted
        finally:
            start = time.monotonic()
            docker("start", db)
    eventually(lambda: lab.health()["readiness"] == 200)
    lab.emit("postgres_readiness_restored", seconds=round(time.monotonic() - start, 2))
    assert incident(lab, "db-before-stop") == (201, committed, "true")
    keys = ("db-during-stop", "db-in-flight")
    ids = [committed]
    path = lab.project_path + "/incidents"
    for key in keys:
        attempts = Counter()
        begin_retry = time.monotonic()

        def retry():
            status, payload, _ = lab.request("POST", path, lab.actor.token, {"title": key}, key)
            code = (payload or {}).get("error")
            attempts[str(status)] += 1
            if attempts.total() == 1:
                lab.emit("postgres_retry_first", operation=key, status=status, code=code)
            if status == 201:
                return payload["id"]
            if status != 409 or code != "idempotency_request_in_progress":
                raise AssertionError((status, code))
            return None

        after_restart = eventually(retry, seconds=lab.args.postgres_retry_deadline, interval=2)
        assert incident(lab, key) == (201, after_restart, "true")
        lab.emit("postgres_retry_succeeded", operation=key, seconds=round(time.monotonic() - begin_retry, 2),
                 attempts=dict(attempts))
        ids.append(after_restart)
    recovered(lab, "postgres", ids, start)
    mismatch = lab.request("POST", path, lab.actor.token, {"title": "changed request"}, "db-in-flight")[0]
    assert mismatch == 422, mismatch
    assert lab.sql(f"""SELECT count(*) FROM incidents WHERE project_id='{lab.project}'
      AND title IN ('db-before-stop','db-during-stop','db-in-flight')""") == "3"
    lab.emit("idempotency_verified", replay_status=201, same_id=True, changed_payload_status=mismatch)


def chaos(lab):
    lab.refresh()
    scenarios = {"rabbit": rabbit_recovery, "worker": worker_recovery, "postgres": postgres_recovery}
    for name in lab.args.faults:
        scenarios[name](lab)


def permission_check(lab, number):
    member = lab.permission_actor
    membership = f"{lab.members_path}/{member.id}"
    environments = lab.project_path + "/environments"
    definition = {"name": f"soak-env-{number}", "tier": "STAGING"}
    lab.expect(200, "PATCH", membership, lab.owner.token, {"role": "ADMIN"})
    environment = lab.expect(201, "POST", environments, member.token, definition)["id"]
    lab.expect(200, "POST", f"{environments}/{environment}/archive", member.token)
    lab.expect(200, "PATCH", membership, lab.owner.token, {"role": "MEMBER"})
    lab.expect(403, "POST", f"{environments}/{environment}/restore", member.token)


def websocket_check(lab, lap):
    source = Path(__file__).with_name("realtime_probe.mjs")
    payload = json.dumps({"port": lab.port, "token": lab.actor.token, "project": lab.project,
                          "title": f"soak-websocket-{lap}"})
    result = subprocess.run(["node", str(source)], input=payload, text=True, capture_output=True, timeout=18)
    if result.returncode:
        raise RuntimeError(result.stderr.strip())
    lab.emit("soak_websocket", lap=lap, **json.loads(result.stdout))


def soak(lab):
    if not lab.args.soak_seconds:
        return
    start = time.monotonic()
    refresh_at = start + 450
    lap = 0
    total_statuses = Counter()
    lab.sample("soak_begin", target_seconds=lab.args.soak_seconds, target_rps=lab.args.soak_rps)
    while (remaining := start + lab.args.soak_seconds - time.monotonic()) > 2:
        now = time.monotonic()
        if now >= refresh_at:
            lab.refresh()
            refresh_at = now + 450
        # Probe permission changes every five samples, without unbounded environment creation.
        if lap % 5 == 0:
            permission_check(lab, lap)
            lab.emit("soak_permissions", lap=lap, promotion=201, demotion=403)
            if lab.args.websocket:
                websocket_check(lab, lap)
        row = workload(lab, 6, min(lab.args.soak_interval, remaining), f"soak-{lap}",
                       write_every=20, target_rps=lab.args.soak_rps)
        total_statuses.update(row["statuses"])
        lab.sample("soak_sample", lap=lap, elapsed_seconds=round(time.monotonic() - start, 1), **row)
        lap += 1
    drain_seconds = lab.drain()
    lab.sample("soak_end", elapsed_seconds=round(time.monotonic() - start, 1),
               drain_seconds=drain_seconds, samples=lap, statuses=dict(total_statuses))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", required=True)
    parser.add_argument("--revision", default="unspecified")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--users", type=int, default=192)
    parser.add_argument("--steps", type=int, nargs="*", default=[1, 8, 24, 48, 96, 192])
    parser.add_argument("--paced-steps", type=int, nargs="*", default=[48, 96, 192])
    parser.add_argument("--requests-per-client", type=float, default=2)
    parser.add_argument("--stage-seconds", type=int, default=30)
    parser.add_argument("--event-burst", type=int, default=1000)
    parser.add_argument("--postgres-retry-deadline", type=int, default=30,
                        help="maximum seconds to accept the same operation after PostgreSQL recovery")
    parser.add_argument("--faults", nargs="+", choices=["rabbit", "worker", "postgres"],
                        default=["rabbit", "worker", "postgres"])
    parser.add_argument("--soak-seconds", type=int, default=7200)
    parser.add_argument("--soak-rps", type=int, default=30)
    parser.add_argument("--soak-interval", type=int, default=120)
    parser.add_argument("--websocket", action="store_true", help="probe STOMP during soak (requires Node.js 22+)")
    parser.add_argument("--only", choices=["all", "performance", "chaos", "soak"], default="all")
    args = parser.parse_args()
    if (args.users < (2 if args.only in ("all", "chaos") and "rabbit" in args.faults else 1) or args.event_burst < 0 or not math.isfinite(args.requests_per_client)
            or args.requests_per_client <= 0 or not all(1 <= n <= 512 for n in args.steps + args.paced_steps)) or min(
            args.stage_seconds, args.soak_interval, args.soak_rps, args.postgres_retry_deadline) < 1 or args.soak_seconds < 0:
        parser.error("invalid user count, concurrency or duration")
    if args.websocket and shutil.which("node") is None:
        parser.error("--websocket requires Node.js 22 or later")
    def interrupted(_signal, _frame):
        raise KeyboardInterrupt("test interrupted")

    signal.signal(signal.SIGTERM, interrupted)
    with args.output.open("x", encoding="utf-8") as stream:
        lab = Lab(args, stream)
        try:
            lab.setup()
            if args.only in ("all", "performance"):
                performance(lab)
                if args.event_burst:
                    event_drain(lab)
            if args.only in ("all", "chaos"):
                chaos(lab)
            if args.only in ("all", "soak"):
                soak(lab)
            lab.emit("complete")
        except (Exception, KeyboardInterrupt) as exc:
            lab.emit("failed", error=f"{type(exc).__name__}: {exc}")
            raise
        finally:
            lab.cleanup()


if __name__ == "__main__":
    main()
