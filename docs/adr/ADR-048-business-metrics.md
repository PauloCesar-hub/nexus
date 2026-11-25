# ADR-048 - Business metrics from integration events and error codes

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 9.5 asks for custom business metrics: issues created, 409 conflicts,
login failures and cache hits. Cache hits already existed
(`nexus.cache.requests{cache,result}`, ADR-033).

The tempting design is a counter in every service. That scatters metrics code
across contexts and counts actions that later roll back.

## Decision

### `nexus.business.events{type}`: one counter fed by every integration event
- `BusinessEventMetrics` is a `@TransactionalEventListener(AFTER_COMMIT)` on
  `IntegrationEvent`. Every state change already publishes one (ADR-024), so
  issues created, deployments requested and finished, incidents opened,
  logins and members joining are all counted with **no code in any context**.
- **After commit only:** a rolled-back action is not a business fact. It is
  tested by publishing an event in a transaction that rolls back.
- **The tag is the event's simple class name,** a closed set with one value
  per event class. It is never an id, a tenant or a user. A test scans every
  tag for UUID-looking values.

### `nexus.api.errors{status, code}`: every error body, by its stable code
- It is counted in `ProblemResponse.of`, the one place every error body is
  built, by exception handlers and filters alike (ADR-010). That covers:
  - **409 conflicts by code**: `version_conflict`, `invalid_transition`,
    `deployment_in_progress`... including codes that come from exceptions,
    such as `StateConflictException.code()`;
  - **login failures**: `invalid_credentials`;
  - **throttling**: `too_many_attempts` (per account) and `rate_limited`
    (per IP or user).
- Codes are a closed, stable set, but **any value not shaped like a code**
  (`[a-z_]{1,40}`) is counted as `other`. A bug can never turn the label
  unbounded; a unit test feeds it a UUID and a sentence.
- It uses Micrometer's global registry (`Metrics`), because `ProblemResponse`
  is a static helper called from filters. Boot binds its registries to the
  global one (`management.metrics.use-global-registry`, default true). The
  integration test reads the counter through Boot's `MeterRegistry` bean,
  which proves that wiring.

### The "Nexus - Business" dashboard
A fifth provisioned dashboard:
- issues created per minute;
- the top 10 business event types;
- 409s by code;
- login failures, per-account throttling and per-IP rate limiting;
- app cache hit rate;
- deployments finished in the last hour by status, and incidents opened.

## Verification
- `BusinessMetricsIntegrationTest`: a committed action counts and a
  rolled-back one does not; 409 and 401 are counted by code; no tag carries an
  id.
- `ProblemResponseMetricsTest`: counts by status and code, and malformed codes
  become `other`.
  - The first version asserted "exactly one counter". That is wrong with a
    JVM-wide global registry, which holds other tests' counters. It now
    asserts the real property: no code label outside the code shape exists.
- Mutation testing, 4/4 killed: a plain listener counting before the commit;
  raw codes as labels; event contents as the tag; errors not counted.
- **Live,** on the isolated full stack under 12,087 requests:
  - **all 48 queries of the 5 dashboards return data**;
  - `IssueCreated` was about 15/s;
  - 409 by code showed `deployment_in_progress`;
  - throttling separated per account (0.13/s) from per IP (1.86/s);
  - deployments in the last hour were about 170 SUCCEEDED and 181
    ROLLED_BACK, from the load's `+fail-verify` releases.

## Consequences
- **A new integration event is a business metric for free.** Its class name
  becomes a label value, so event classes must stay a bounded set; they do,
  since there is one per action.
- **A new error code needs nothing extra.** It just has to follow the code
  shape, or it is counted as `other`.
