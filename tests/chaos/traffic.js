// Steady traffic during a chaos experiment (ROADMAP 13.3). Started by tests/chaos/chaos.py.
//
// VUS users, each: an action, then a pause of THINK_MIN..THINK_MAX seconds (about 100 RPS
// with the defaults), 80 % reads / 20 % writes. Every request is printed as one line,
//   R <start epoch ms> <op> <status> <elapsed ms>
// (status 0 = no response), and every acknowledged write as
//   ACK <issue|comment> <id>
// so chaos.py can rebuild the timeline per second and check that no acknowledged write was
// lost. The client timeout is 10 s, as a real client would give up.
import http from "k6/http";
import { sleep } from "k6";
import { SharedArray } from "k6/data";
import exec from "k6/execution";

const API = __ENV.API || "http://nginx";
const VUS = parseInt(__ENV.VUS || "40", 10);
const DURATION = __ENV.DURATION || "210s";
const THINK_MIN = parseFloat(__ENV.THINK_MIN || "0.3");
const THINK_MAX = parseFloat(__ENV.THINK_MAX || "0.5");

const accounts = new SharedArray("accounts", () => JSON.parse(open("/data/accounts.json")));

export const options = {
  scenarios: { users: { executor: "constant-vus", vus: VUS, duration: DURATION, gracefulStop: "15s" } },
  discardResponseBodies: true,
};
http.setResponseCallback(http.expectedStatuses({ min: 200, max: 299 }));

function account() {
  return accounts[(exec.vu.idInTest - 1) % accounts.length];
}

function key() {
  let s = "";
  for (let i = 0; i < 32; i++) s += Math.floor(Math.random() * 16).toString(16);
  return s;
}

function call(op, method, path, body, idempotent, read) {
  const headers = { Authorization: `Bearer ${account().token}` };
  if (body !== null) headers["Content-Type"] = "application/json";
  if (idempotent) headers["Idempotency-Key"] = key();
  const params = { headers, tags: { name: op }, timeout: "10s", responseType: read ? "text" : "none" };
  const started = Date.now();
  const res = http.request(method, `${API}${path}`, body === null ? null : JSON.stringify(body), params);
  console.log(`R ${started} ${op} ${res.status} ${Date.now() - started}`);
  return res;
}

function anyIssue(a) {
  return a.issues[Math.floor(Math.random() * a.issues.length)];
}

export default function () {
  const a = account();
  const r = Math.random() * 100;
  if (r < 45) {
    call("list_issues", "GET", `/projects/${a.project}/issues?limit=20`, null);
  } else if (r < 80) {
    call("get_issue", "GET", `/issues/${anyIssue(a)}`, null);
  } else if (r < 95) {
    const res = call("create_issue", "POST", "/issues",
      { projectId: a.project, title: `Chaos ${exec.vu.idInTest}-${exec.vu.iterationInScenario}` }, true, true);
    if (res.status === 201) console.log(`ACK issue ${JSON.parse(res.body).id}`);
  } else {
    const res = call("add_comment", "POST", `/issues/${anyIssue(a)}/comments`, { body: "Seen during chaos." }, true, true);
    if (res.status === 201) console.log(`ACK comment ${JSON.parse(res.body).id}`);
  }
  sleep(THINK_MIN + Math.random() * (THINK_MAX - THINK_MIN));
}

export function handleSummary() {
  return {};
}
