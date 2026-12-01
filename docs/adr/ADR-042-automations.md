# ADR-042 - Automations: event-triggered rules with a closed set of actions

**Status:** Accepted. Amended by [ADR-075](ADR-075-large-organizations.md): a repeated failure is a note on the
unresolved incident, not a new one.
**Date:** 2026-11-25

## Context

ROADMAP 8.5 asks for automations, "a rules engine", and requires this ADR
before any code. 8.2 (deployments) and 8.3 (incidents) now exist and publish
integration events, so there is something to automate.

The risks of a rules engine are well known:
- **Expressiveness creep:** a language nobody can reason about.
- **Loops:** an automation triggering another, endlessly.
- **Duplicate effects:** at-least-once delivery means an action runs twice.
- **Tenant leaks:** a rule reacting to another organization's events.
- **One failing rule blocking the others.**

## Decision

### Shape: trigger → condition → action, all closed enums
- **No expression language.** A trigger is an integration event type; a
  condition is a few typed fields; an action is one of a closed set. Adding
  any of them is a code change with a test, which is the point.
- **An automation belongs to a project.** It reacts only to that project's
  events and acts only inside it, managed with `project.manage`.

| Trigger | Fires on | Conditions (all optional) | Allowed action |
|---|---|---|---|
| `DEPLOYMENT_FINISHED` | `DeploymentStatusChanged` into a terminal status | `statuses` (any of SUCCEEDED, FAILED, ROLLED_BACK, ROLLBACK_FAILED, CANCELLED), `environmentId` | `OPEN_INCIDENT` (with a severity) |
| `INCIDENT_OPENED` | `IncidentOpened` | `minSeverity` (SEV1 is the most severe) | `ADD_INCIDENT_NOTE` (plain text, at most 2,000 characters, e.g. a runbook link) |

- Each trigger allows exactly one action, enforced in the domain and by a
  database CHECK. The pairs are the only ones whose target is unambiguous:
  - a deployment has a project and an environment to open an incident in;
  - an opened incident is where a note goes.
- **Team notifications are not an action in v1.** Notifications (ADR-029) are
  built around issues (`issue_id NOT NULL`, visibility filtered by the issue).
  Notifying a team needs that context generalised first, in its own decision.

### No loops, by construction
- Each action declares the triggers it can cause:

  | Action | Causes |
  |---|---|
  | `OPEN_INCIDENT` | `INCIDENT_OPENED` |
  | `ADD_INCIDENT_NOTE` | nothing |

- So the graph `DEPLOYMENT_FINISHED → OPEN_INCIDENT → INCIDENT_OPENED →
  ADD_INCIDENT_NOTE → ∅` is acyclic. A unit test walks it and fails on any
  cycle, so a future action that could re-trigger itself cannot be added
  silently.
- Chaining is intended: an automation-opened incident gets its runbook note
  from another automation.

### Execution: an `IntegrationEventConsumer`, exactly once per (automation, event)
- `AutomationConsumer` is fed by the outbox relay: at least once, unordered
  (ADR-025), deduplicated per event by `ProcessedEvents` (ADR-028).
- For every enabled automation of the event's project with the matching
  trigger and conditions, it first **claims** the run:
  `INSERT INTO automation_runs (automation_id, event_id) ... ON CONFLICT DO NOTHING`.
  Then it acts, all in the delivery's transaction. A redelivery finds the
  claim and does nothing again. The unique key is a safety net under
  `ProcessedEvents`.
- **Decided from current state:** a disabled automation does nothing, even for
  an event from before it was disabled. An archived project is recorded as
  `SKIPPED` (`project_archived`) and the action is not attempted. Content
  writes into archived projects are refused everywhere else (ADR-017).
- **No exception crosses a transactional bean to be caught.** Preconditions
  use the transactional project lock (`ProjectAccessService.lockActive`, CLAUDE.md). An
  unexpected failure fails the whole delivery, which is retried and then
  dead-lettered, rather than being half-applied.
- **Tenant:** automations are looked up by the event's project, so the action
  runs in the tenant the event came from. The incident is opened with the
  event's organization and project ids; no request scope is involved.

### What an action leaves behind
- **`OPEN_INCIDENT`:**
  - an incident with `source = AUTOMATION` and `automation_id` set (a CHECK
    ties the two);
  - no author, the automation's severity, the deployment's environment;
  - a title built from the facts, e.g.
    `Deployment FAILED (automation: <name>)`. The environment is the incident's
    `environmentId`, not repeated in text;
  - it gets an INCIDENT-n number like any other (ADR-040).
- **`ADD_INCIDENT_NOTE`:** a NOTE line on the incident's timeline.
- **The run** (`automation_runs`: outcome DONE or SKIPPED, a reason code,
  the resulting incident) is listed per automation, newest first, keyset
  paginated. It is also an integration event, `AutomationRan`, so it reaches
  the audit trail.
- **The audit actor** is the principal the relay replays: the person whose
  request caused the triggering event. The automation and the run identify
  the rule.

### Management
- **Create, enable and disable:** `project.manage` on an active project.
- **Read the automations and their runs:** project visibility.
- At most **50 automations per project** (disabled included), counted under
  the project row lock. The list is therefore not paginated.
- **Never deleted:** runs and incidents reference automations.
- **No editing:** to change an automation, disable it and create another. A
  run must always refer to the rule as it was when it fired.
- **Audit:** `AUTOMATION_CREATED`, `AUTOMATION_ENABLED`,
  `AUTOMATION_DISABLED` and `AUTOMATION_RAN`, with ids and enums only. The
  name and the note are user text.

## Consequences
- A new trigger or action is a deliberate change. It needs:
  - its row in the trigger/action tables;
  - its "causes" entry (the acyclicity test);
  - the CHECK constraint updated;
  - tests.
- **Ruled out on purpose for v1:**
  - free-form conditions or expressions;
  - organization-wide automations;
  - schedules or time-based triggers;
  - webhooks to external systems. Those are an egress and SSRF decision of
    their own.
  - team notifications (see above).
