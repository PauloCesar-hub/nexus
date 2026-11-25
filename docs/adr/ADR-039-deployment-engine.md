# ADR-039 - Deployment engine: one step per event, decided from current state

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 8.2 asks for a deployment engine whose work flows like this:

command → outbox → RabbitMQ → worker → build → test → artifact → deploy →
health check → **rollback on failure**

It also asks for an explicit state machine, and for a fake or simulated
executor first, with real integrations later. Environments (ADR-038) are the
targets.

The difficult part is not the happy path. It is what happens when:
- the worker dies mid-step;
- an event is delivered twice, late, or out of order (at least once,
  unordered: ADR-025/027);
- a person cancels while a step is running;
- two people deploy to the same environment at once.

## Decision

### The state machine (`DeploymentTransitions`, the only place that knows it)

```
QUEUED -> BUILDING -BUILD-> TESTING -TEST-> DEPLOYING -DEPLOY-> VERIFYING -VERIFY-> SUCCEEDED
             |                 |                 |                    |
             +---- FAILED <----+                 +--> ROLLING_BACK <--+   (FAILED if nothing to roll back to)
                                                        -ROLLBACK-> ROLLED_BACK | ROLLBACK_FAILED
any in-flight status -> CANCELLED (a person)
```

- **The "artifact" step from the roadmap is folded into BUILD.** BUILD
  produces the artifact; a separate status would add nothing until a real
  executor has to report it.
- **A rollback only follows a failure in DEPLOY or VERIFY.** Those are the
  steps that touched the environment.
  - A BUILD or TEST failure changed nothing, so it is just `FAILED`.
  - The target is the environment's **latest SUCCEEDED** deployment. Failed
    or rolled-back ones in between are skipped (tested).
  - With no such deployment, the result is `FAILED`: there is nothing to go
    back to.
- **`failed_step` keeps the FIRST failure.** A failed rollback is told apart
  by its status, `ROLLBACK_FAILED`. The interesting question stays "what
  broke?" (DEPLOY), not "what broke last?" (ROLLBACK).

### Choreography: one step per delivery

- `POST .../deployments` inserts a QUEUED row and publishes
  `DeploymentRequested` in the request's transaction (outbox), then answers
  **202**.
- The worker (`DeploymentRunner`, an `IntegrationEventConsumer`) receives
  "deployment X reached status S". In the delivery's transaction, together
  with the `processed_events` record (ADR-028), it:
  1. reloads X; **if X is no longer in S, it does nothing**. A duplicate, a
     late redelivery and a cancelled deployment all land here, and the
     decision comes from current state, never from event order;
  2. runs S's step on the `DeploymentExecutor`;
  3. moves X with **`UPDATE ... WHERE id = ? AND status = S`**, writes the
     timeline line and publishes `DeploymentStatusChanged(S -> next)`, which is
     the trigger for the next step.
- **Consequences:**
  - A crash before commit redelivers the event, and the step runs again.
    Executors must therefore be idempotent per `(deploymentId, step)`.
  - A cancel and a step that finish together: the conditional UPDATE lets
    exactly one win. The loser publishes nothing (tested on the repository).
    Cancel also locks the row (`SELECT ... FOR UPDATE`) before reading the
    status it moves from.
- **Fed by RabbitMQ with messaging on.** `DeploymentSubscriptionConfig` sets
  up queue `nexus.deployments` with 5 attempts 10 s apart, then the DLQ.
  - With messaging off, the outbox relay calls the runner locally. A consumer
    is local OR remote, never both (ADR-027).
  - Only worker instances consume (ADR-030).
- Orchestration (one long-running process stepping through the pipeline)
  was rejected. Its progress would live in memory, and surviving a crash
  would need exactly the persisted state and redelivery we already have.

### The executor contract (`DeploymentExecutor`)

- Returning `true` or `false` is a **definitive** answer: the step passed or
  failed, and the failure drives the state machine.
- **Throwing** means "could not find out" (network, executor down). The
  delivery is retried; after the broker's attempts it goes to the DLQ.
  - The deployment then stays in its status, and **cancel is the escape
    hatch**, so an environment is never blocked forever.
  - A watchdog for stuck deployments is a later addition, if operations show
    the need.
- **The step runs inside the delivery transaction.** That is fine for a
  fast executor. A real, long-running one must **start** work in `execute`
  and report back later through a callback that moves the state; it must
  never hold a database connection for a ten-minute build. This is the main
  limit of 8.2, and it is deliberate.
- **8.2 ships `SimulatedDeploymentExecutor`:**
  - every step succeeds unless the release's semver build metadata says
    otherwise: `1.4.2+fail-verify`, or `1.0+fail-deploy.fail-rollback`;
  - it is deterministic, so failures and rollbacks can be tested and
    demonstrated without a test-only hook;
  - `nexus.deployment.executor` selects the implementation.

### Concurrency and limits

- **One deployment in flight per environment:** a partial unique index,
  `uq_deployments_active_environment WHERE status IN (in-flight)`, gives
  `409 deployment_in_progress`.
  - It is enforced by the database, not by a pre-check.
  - Another environment of the same project is unaffected.
- A `CHECK` constraint ties `finished_at` to terminal statuses, so a terminal
  status without a finish time cannot be written.

### Access (tier policy, as foreseen in ADR-038)

- **`PRODUCTION` needs `project.manage` (403).** The other tiers need only
  that the caller can write to the project, which must be active (409
  `project_archived`).
- An archived environment gives `409 environment_archived`.
- Everything starts with project visibility, so another tenant's ids are the
  same 404 as nonexistent ones (tenant-escape tests). Environment and
  deployment ids are resolved within the project in the path.
- **Cancel:** the requester or a project manager (403 otherwise). A finished
  deployment gives `409 deployment_finished`.
  - Cancelling **stops tracking**; it does not undo a step that already ran.
- **The request honours `Idempotency-Key`** (ADR-028): a retried POST deploys
  once.

### Observability and audit

- **Timeline:** `deployment_transitions` holds every change, in the same
  transaction. It is served by `GET /projects/{id}/deployments/{deploymentId}`.
- **Audit:**
  - `DEPLOYMENT_REQUESTED` and `DEPLOYMENT_STATUS_CHANGED` (from, to,
    failedStep) are recorded with the **requester as actor**; the relay
    replays the request's principal.
  - The tenant comes from the event.
  - The release is user input and is not recorded.
- **Metric:** `nexus.deployments.finished{status}`, counted **after commit**
  only, and logged the same way.
- **History:** `GET .../environments/{envId}/deployments` is keyset-paginated
  newest first, on `idx_deployments_environment_created` (the EXPLAIN plan is
  asserted).

## Consequences

- Real executors (CI, Kubernetes) plug in behind `DeploymentExecutor`. Before
  one of them can be long-running, the start-and-callback flow above has to
  be built.
- Incidents (8.3) can link to deployments by id, and automations (8.5) can
  react to `DeploymentStatusChanged`.
- Not in 8.2, on purpose:
  - approvals or a deploy freeze;
  - promotion between environments;
  - concurrency across environments (e.g. "staging before production");
  - a watchdog for stuck deployments;
  - realtime push of progress (clients poll the detail, a small change on
    ADR-031).
