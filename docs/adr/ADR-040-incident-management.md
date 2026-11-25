# ADR-040 - Incident management: INCIDENT-n, a strict workflow, rules that open incidents

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 8.3 asks for three things:
- incidents that are created **automatically from a metric rule** (e.g.
  `error_rate > 5%`);
- `INCIDENT-n` keys;
- the state machine OPEN → ACKNOWLEDGED → INVESTIGATING → MITIGATED →
  RESOLVED, with a **full timeline**.

There is no metrics pipeline yet; observability is Phase 9.

## Decision

### A new bounded context: `incident`
- It reaches projects through `ProjectAccessService` and environments through
  `EnvironmentService.belongsTo`, in the `deployment` context's application
  layer (R6). Every reference is by id.
- An incident belongs to a project. It may name one of that project's
  environments, and a foreign one is a 400.

### Keys: `INCIDENT-n` per organization
- On-call people say "INCIDENT-42" across all of an organization's services,
  so the number is per organization, not per project.
- The number comes from `incident_counters`, through an atomic
  `INSERT ... ON CONFLICT DO UPDATE SET last_number = last_number + 1 RETURNING`,
  in the same transaction as the insert (ADR-018). It is never `max + 1`.
  - Tested: 8 concurrent opens get 1–8, with no duplicates and no gaps.
  - The counter row serializes openings per organization. That is a
    deliberate trade: incident creation is rare, and gap-free keys matter for
    post-mortems.

### The workflow (`IncidentTransitions`, the only place that knows it)

```
OPEN          -> ACKNOWLEDGED | RESOLVED (false alarm)
ACKNOWLEDGED  -> INVESTIGATING | MITIGATED | RESOLVED
INVESTIGATING -> MITIGATED | RESOLVED
MITIGATED     -> INVESTIGATING (it came back) | RESOLVED
RESOLVED      -> final
```

- **Acknowledging is never skipped on the way to work.** "Someone owns this"
  is the first thing a responder says, and it is what time-to-acknowledge
  measures.
- Resolving straight from OPEN is allowed for false alarms. The timeline
  shows the incident was never acknowledged.
- **RESOLVED is final.** A recurrence is a new incident with its own timeline,
  so time-to-resolve stays meaningful and post-mortems are about one event.
- **MITIGATED → INVESTIGATING clears `mitigated_at`**: the mitigation did not
  hold. `acknowledged_at` keeps the first acknowledgement and `resolved_at`
  is set once. These columns are the input to MTTA and MTTR later
  (Phase 9).
- **Status changes require `expectedVersion`** and go through a
  version-conditioned UPDATE (ADR-002).
  - The order of checks is: project access first (another tenant's incident
    is the same 404 even with a wrong version, which is tested), then the
    version (409 `version_conflict` with `currentVersion`), then the
    workflow (409 `invalid_transition` with `currentStatus` and `allowed`,
    as for issues, ADR-015).
  - The detail response carries `allowedTransitions`, so a UI offers only
    legal moves.

### The timeline
- `incident_timeline` holds OPENED (with the metric value for rule-opened
  incidents), every STATUS_CHANGED and NOTEs. Each line has its actor and
  time, and is written in the same transaction as the change.
- **Notes are user text:** at most 5,000 characters, stored and returned
  verbatim, never rendered (ADR-016). They are allowed after RESOLVED,
  because that is where the post-mortem starts.
- The timeline is keyset-paginated, oldest first.

### Rules that open incidents
- **`alert_rules`:**
  - `metric comparator threshold → severity`, e.g. `error_rate GT 5 → SEV2`;
  - optionally scoped to one environment of the project;
  - compared exactly with `NUMERIC(20, 6)` and `BigDecimal`, never doubles;
  - never deleted, only **disabled**, because incidents reference them.
- **`POST /projects/{id}/metric-samples {metric, value, environmentId?}`** is
  where a monitoring system pushes samples. Every enabled rule of the project
  that the sample breaches opens an incident, unless the rule already has an
  **unresolved** one. A breach that continues does not page people again for
  every sample.
  - **Concurrency:** the decision ("unresolved incident for this rule? if not,
    open one") runs under a `SELECT ... FOR UPDATE` on the rule row, and the
    rule is re-checked there (it may have just been disabled).
  - Tested: 8 concurrent breaching samples open one incident and use one
    number.
  - `uq_incidents_unresolved_rule` is the safety net under the lock.
- A sample that does not breach changes nothing: **people resolve incidents**.
  Auto-resolve would close an incident nobody looked at.
- The rule-opened incident has `source = METRIC_RULE`, no author, a title
  built from the rule (not free text), and the sample value on its OPENED
  line. The audit actor is whoever pushed the sample.
- **Until Phase 9 the pusher is a user with write access.** Service accounts
  and an Alertmanager-style webhook come with observability.

### Access
- **Read:** project visibility.
- **Open, move, add notes, push samples:** write access to an active project.
  Incident response must not wait for a manager.
- **Create or disable rules:** `project.manage`, because a bad rule pages
  people. At most 100 rules per project, disabled ones included, counted
  under the project row lock. The rule list is therefore not paginated.
- All ids are resolved within the project in the path. Another tenant's ids
  get the same 404 as nonexistent ones, and every write was tried across
  tenants with the database left untouched.

### Listings
- `GET /projects/{id}/incidents` is newest first, keyset on
  `(opened_at, id)` over `idx_incidents_project_opened`.
- `?unresolvedOnly=true` has its own partial index,
  `idx_incidents_project_unresolved_opened`, and its own cursor fingerprint
  (a cursor from the other listing is a 400).
- Both EXPLAIN plans are asserted.

### Audit
- `INCIDENT_OPENED` (severity, source), `INCIDENT_STATUS_CHANGED` (from,
  to), `INCIDENT_NOTE_ADDED`, `ALERT_RULE_CREATED` and `ALERT_RULE_DISABLED`.
- Ids and enums only. Titles and notes are user text and never reach the
  audit trail.

## Consequences
- Phase 9 can compute MTTA and MTTR from the timestamps, and should replace
  user-authenticated sample pushing with service accounts.
- 8.5 automations can react to `IncidentOpened` and `IncidentStatusChanged`
  (integration events).
- Not in 8.3, on purpose:
  - assignment or on-call rotation;
  - linking an incident to a deployment ("caused by" the deployment that
    just finished); that is the obvious next link, by id;
  - severity changes after opening;
  - notifications or paging;
  - windowed rules ("for 5 minutes"). A rule is evaluated per sample, which
    makes noisy metrics noisy. Windowing needs sample storage.
