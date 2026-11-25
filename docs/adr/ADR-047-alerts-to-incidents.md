# ADR-047 - Prometheus alerts open incidents through an Alertmanager webhook

**Status:** Accepted
**Date:** 2026-11-25

## Context

ROADMAP 9.4 asks for alert rules that feed incident auto-creation (8.3).

8.3 already opens incidents from *pushed* metric samples against per-project
rules (ADR-040), and anticipated "an Alertmanager-style webhook in Phase 9".
Phase 9 now has Prometheus scraping the platform (ADR-045/046). The alerts
that matter at this level are about the **platform**: error ratio, latency,
dead letters, pool saturation, targets down. Those are not about a customer
tenant's project.

## Decision

### Rules in Prometheus, delivery by Alertmanager
- `infra/observability/alert-rules.yml` holds six rules, checked with
  `promtool`:

  | Alert | Condition | Severity |
  |---|---|---|
  | `NexusHighErrorRate` | 5xx ratio > 5 % for 5 m | critical |
  | `NexusHighLatency` | p95 > 1 s for 10 m | warning |
  | `NexusDeadLetters` | any `.dlq` holding messages for 1 m | high |
  | `NexusConnectionPoolSaturated` | Hikari pending > 0 for 5 m | warning |
  | `NexusEventDeliveryFailures` | delivery errors for 10 m | warning |
  | `NexusTargetDown` | `up == 0` for 2 m | critical |

- `alertmanager.yml` (`amtool`-checked) sends everything to Nexus, with
  `send_resolved: true`, `group_wait` 10 s and `repeat_interval` 1 h.
- Prometheus evaluates every 15 s.

### The webhook: `POST /integrations/alertmanager`
- **Public in the JWT sense** (`PublicEndpoints`, pinned in
  `DenyByDefaultIntegrationTest`): Alertmanager is not a user.
- **Its credential is a dedicated token, in its own scheme:**
  `Authorization: NexusWebhook <token>`.
  - It is not `Bearer`. `JwtAuthenticationFilter` validates every Bearer
    credential as a JWT and answered 401 first. Special-casing a route in the
    deny-by-default filter was rejected; Alertmanager sets the scheme with
    `http_config.authorization.type`.
  - The comparison is constant-time (`MessageDigest.isEqual`).
  - The token comes from `NEXUS_ALERTMANAGER_TOKEN`. In the Alertmanager
    container it is written to `/tmp/nexus-token` at start, because
    Alertmanager does not expand variables. It never appears in a file in the
    repository or in a log: the API log was checked during the live run.
- **Off by default:** without a token the endpoint answers 404, so a default
  deployment exposes nothing new.
- **With a token but no valid operations project:** 503
  `alerting_not_configured`. Alertmanager retries, so no alert is lost while
  an operator fixes the configuration. A project of another organization is
  the same misconfiguration.

### Where incidents go, and how
- **The operations project.** It is configured by
  `nexus.alerting.organization-id` and `nexus.alerting.project-id`: platform
  alerts belong to whoever runs Nexus. The audit trail records them in that
  organization, with no actor.
- **firing:** opens an incident with `source = ALERTMANAGER` and the alert's
  **fingerprint** (V28). The severity comes from the `severity` label:
  critical is SEV1, high SEV2, warning SEV3, anything else SEV4. The title is
  `<alertname>: <summary>`, capped at 200 characters.
- **One unresolved incident per fingerprint.** A re-sent alert answers
  `ALREADY_OPEN`. `uq_incidents_unresolved_alert` is the safety net.
- **resolved:** a NOTE on the incident ("resolved at the source…"). The
  incident stays OPEN: **people resolve incidents** (ADR-040). After a person
  resolves it, the same alert firing again is a new incident, a recurrence.
- **Concurrency:** deliveries serialize on the operations project's row lock
  (`lockActive`), and an archived project records nothing.
  - A per-fingerprint advisory lock was written first. Mutation testing showed
    it was **redundant**: removing it broke nothing, because the project lock
    already serializes deliveries. It was removed.
  - Removing the project lock instead *is* caught: 8 concurrent deliveries of
    one alert must open exactly one incident.
- At most 100 alerts per delivery, matching `max_alerts` (400 above that). A
  malformed fingerprint (anything but 1–64 hex characters) is ignored.

## Verification
- **Tests:** `AlertmanagerWebhookIntegrationTest`, `AlertIngestionServiceTest`
  and `DenyByDefaultIntegrationTest` (the new route is pinned). They cover:
  - open, re-send, resolved note, recurrence after a human resolves;
  - 8 concurrent deliveries give 1 incident;
  - no token, wrong token, a JWT-style `Bearer` token and a wrong scheme are
    all 401, with nothing written;
  - no token configured gives 404; no or a foreign project gives 503;
  - malformed fingerprint, more than 100 alerts, the severity mapping and the
    title cap.
  - Mutation testing: 7/7 killed, after removing the dead lock.
- **Live,** on an isolated full stack:
  - the Redis exporter was stopped;
  - 2.5 minutes later **INCIDENT-1** existed: SEV1, "NexusTargetDown: redis is
    not being scraped", in the operations project;
  - after the exporter was restarted, the "resolved at the source" note
    landed within a minute and the incident stayed OPEN;
  - the audit trail held `INCIDENT_OPENED` and `INCIDENT_NOTE_ADDED` in the
    operations organization;
  - the token appeared 0 times in the API log.

## Consequences
- Per-tenant alerting stays the 8.3 path (project alert rules and pushed
  samples). Platform alerting is this path.
- Not in 9.4: silences or inhibition rules beyond Alertmanager's defaults, and
  routing alerts to teams (8.4) or on-call. Teams could own an alert through a
  label later.
