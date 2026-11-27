// k6 load scenario (ROADMAP 13.1). Started by tests/load/lab.py - not meant to be run by hand.
//
// One VU = one person using the product: an action, then a pause (THINK_MIN..THINK_MAX
// seconds). That is the "concurrent users" of the roadmap: N VUs offer about
// N / mean-think-time requests per second, and the server's answer decides how many it gets
// (closed model: a slow server slows its users down, as real ones do).
//
// The accounts were seeded by lab.py: ACCOUNTS (default 1000) across ORGS organizations, each
// with one project of seeded issues. VUs share accounts round-robin, so per-user and per-tenant
// rate limits (ADR-035) stay ON and are not what is measured: at 10,000 VUs one account
// carries ~10 VUs (~10 req/s, limit 50/s) and one organization ~100 VUs (~100 req/s, limit
// 500/s). A 429 is still counted and reported.
import http from "k6/http";
import { sleep } from "k6";
import { Counter } from "k6/metrics";
import { SharedArray } from "k6/data";
import exec from "k6/execution";

const API = __ENV.API || "http://api:8080";
const VUS = parseInt(__ENV.VUS || "100", 10);
const RAMP = __ENV.RAMP || "30s";
const HOLD = __ENV.HOLD || "2m";
const THINK_MIN = parseFloat(__ENV.THINK_MIN || "0.5");
const THINK_MAX = parseFloat(__ENV.THINK_MAX || "1.5");
const OUT = __ENV.OUT || "/out/summary.json";

const accounts = new SharedArray("accounts", () => JSON.parse(open("/data/accounts.json")));

// Weights sum to 100. Reads 85 / writes 15.
const OPERATIONS = [
  ["list_issues", 33],
  ["get_issue", 20],
  ["search_issues", 10],
  ["list_comments", 10],
  ["list_projects", 7],
  ["me", 5],
  ["create_issue", 8],
  ["change_status", 5],
  ["add_comment", 2],
];
const OPS = OPERATIONS.map(([name]) => name);

const outcomes = new Counter("nexus_outcomes"); // tagged {op, outcome}

export const options = {
  scenarios: {
    users: {
      executor: "ramping-vus",
      startVUs: 0,
      stages: [
        { duration: RAMP, target: VUS },
        { duration: HOLD, target: VUS },
      ],
      gracefulRampDown: "10s",
      gracefulStop: "15s",
    },
  },
  discardResponseBodies: true, // bodies are read only where a request asks for them
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max", "count"],
  // A sub-metric only appears in the summary if a threshold names it. These never fail the
  // run (13.1 measures; it does not gate) - they make p50/p95/p99 per operation visible.
  thresholds: Object.fromEntries([
    ["http_req_duration{phase:hold}", ["max>=0"]],
    ["http_req_failed{phase:hold}", ["rate>=0"]],
    ["http_reqs{phase:hold}", ["count>=0"]],
    ...OPS.map((op) => [`http_req_duration{phase:hold,op:${op}}`, ["max>=0"]]),
    ...OPS.map((op) => [`http_reqs{phase:hold,op:${op}}`, ["count>=0"]]),
    ...["ok", "conflict", "rate_limited", "client_error", "server_error", "transport_error"].map(
      (o) => [`nexus_outcomes{phase:hold,outcome:${o}}`, ["count>=0"]]),
  ]),
  // 2xx and the expected 409 (stale version on a status change, ADR-002) are not failures.
  // Anything else is.
  noConnectionReuse: false,
};
http.setResponseCallback(http.expectedStatuses({ min: 200, max: 299 }, 409));

const rampSeconds = parseDuration(RAMP);

function parseDuration(text) {
  const m = /^(\d+)(s|m)$/.exec(text);
  if (!m) throw new Error(`duration ${text}: use Ns or Nm`);
  return parseInt(m[1], 10) * (m[2] === "m" ? 60 : 1);
}

function phase() {
  // Only the HOLD phase is reported: during the ramp the offered load is still changing.
  return exec.instance.currentTestRunDuration / 1000 >= rampSeconds ? "hold" : "ramp";
}

function pick() {
  let r = Math.random() * 100;
  for (const [name, weight] of OPERATIONS) {
    if ((r -= weight) < 0) return name;
  }
  return OPERATIONS[0][0];
}

function outcome(status) {
  if (status === 0) return "transport_error";
  if (status >= 200 && status < 300) return "ok";
  if (status === 409) return "conflict";
  if (status === 429) return "rate_limited";
  if (status >= 500) return "server_error";
  return "client_error";
}

function call(op, method, path, body, extra) {
  // `name` replaces the URL as k6's series key. With the URL (one per issue id) k6 kept 200,000+
  // time series and was OOM-killed at 10,000 VUs once the api got faster (13.2).
  const tags = { op, phase: phase(), name: op };
  const headers = { Authorization: `Bearer ${account().token}`, ...(extra?.headers || {}) };
  if (body !== null) headers["Content-Type"] = "application/json";
  const params = { headers, tags, timeout: "30s" };
  if (extra?.read) params.responseType = "text";
  const res = http.request(method, `${API}${path}`, body === null ? null : JSON.stringify(body), params);
  outcomes.add(1, { op, phase: tags.phase, outcome: outcome(res.status) });
  return res;
}

function account() {
  return accounts[(exec.vu.idInTest - 1) % accounts.length];
}

function anyIssue(a) {
  return a.issues[Math.floor(Math.random() * a.issues.length)];
}

const WORDS = ["deploy", "latency", "billing", "login", "timeout", "cache", "queue", "report"];

function uuid() {
  // Idempotency-Key: any printable ASCII up to 255 (ADR-028); a random hex string is enough.
  let s = "";
  for (let i = 0; i < 32; i++) s += Math.floor(Math.random() * 16).toString(16);
  return s;
}

const NEXT = { BACKLOG: "TODO", TODO: "IN_PROGRESS", IN_PROGRESS: "IN_REVIEW", IN_REVIEW: "DONE", DONE: "TODO", CANCELLED: "TODO" };

export default function () {
  const a = account();
  switch (pick()) {
    case "list_issues":
      call("list_issues", "GET", `/projects/${a.project}/issues?limit=20`, null);
      break;
    case "get_issue":
      call("get_issue", "GET", `/issues/${anyIssue(a)}`, null);
      break;
    case "search_issues":
      call("search_issues", "GET",
        `/projects/${a.project}/issues?limit=20&q=${WORDS[Math.floor(Math.random() * WORDS.length)]}`, null);
      break;
    case "list_comments":
      call("list_comments", "GET", `/issues/${anyIssue(a)}/comments?limit=20`, null);
      break;
    case "list_projects":
      call("list_projects", "GET", `/organizations/${a.organization}/projects?limit=20`, null);
      break;
    case "me":
      call("me", "GET", "/me", null);
      break;
    case "create_issue":
      call("create_issue", "POST", "/issues", {
        projectId: a.project,
        title: `Load ${WORDS[Math.floor(Math.random() * WORDS.length)]} ${exec.vu.idInTest}-${exec.vu.iterationInScenario}`,
      }, { headers: { "Idempotency-Key": uuid() } });
      break;
    case "change_status": {
      // Read, then a version-conditioned write (ADR-002): the read is part of the user action
      // and is measured as get_issue. A 409 means another VU changed it in between - expected.
      const id = anyIssue(a);
      const current = call("get_issue", "GET", `/issues/${id}`, null, { read: true });
      if (current.status === 200) {
        const issue = JSON.parse(current.body);
        call("change_status", "PATCH", `/issues/${id}/status`,
          { status: NEXT[issue.status] || "TODO", expectedVersion: issue.version });
      }
      break;
    }
    case "add_comment":
      call("add_comment", "POST", `/issues/${anyIssue(a)}/comments`, { body: "Looked at it under load." },
        { headers: { "Idempotency-Key": uuid() } });
      break;
  }
  sleep(THINK_MIN + Math.random() * (THINK_MAX - THINK_MIN));
}

export function handleSummary(data) {
  return { [OUT]: JSON.stringify(data) };
}
