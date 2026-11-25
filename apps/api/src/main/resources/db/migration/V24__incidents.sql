-- ROADMAP 8.3 / ADR-040: incident management.

-- "Open an incident when <metric> <comparator> <threshold>", per project, optionally per environment.
CREATE TABLE alert_rules (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    project_id      UUID NOT NULL REFERENCES projects (id),
    environment_id  UUID REFERENCES environments (id),
    metric          VARCHAR(64) NOT NULL,
    comparator      VARCHAR(3) NOT NULL,
    threshold       NUMERIC(20, 6) NOT NULL,
    severity        VARCHAR(4) NOT NULL,
    enabled         BOOLEAN NOT NULL DEFAULT true,
    created_by      UUID NOT NULL REFERENCES users (id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_alert_rules_metric CHECK (metric ~ '^[a-z][a-z0-9_.]{0,63}$'),
    CONSTRAINT chk_alert_rules_comparator CHECK (comparator IN ('GT', 'GTE', 'LT', 'LTE')),
    CONSTRAINT chk_alert_rules_severity CHECK (severity IN ('SEV1', 'SEV2', 'SEV3', 'SEV4'))
);
-- Evaluating a sample: the enabled rules of this project for this metric.
CREATE INDEX idx_alert_rules_project_metric ON alert_rules (project_id, metric) WHERE enabled;

-- INCIDENT-n, per organization: an atomic counter in the same transaction as the insert (ADR-018).
CREATE TABLE incident_counters (
    organization_id UUID PRIMARY KEY REFERENCES organizations (id),
    last_number     BIGINT NOT NULL CHECK (last_number > 0)
);

CREATE TABLE incidents (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    project_id      UUID NOT NULL REFERENCES projects (id),
    environment_id  UUID REFERENCES environments (id),
    number          BIGINT NOT NULL,
    title           VARCHAR(200) NOT NULL,
    severity        VARCHAR(4) NOT NULL,
    status          VARCHAR(20) NOT NULL,
    source          VARCHAR(20) NOT NULL,
    alert_rule_id   UUID REFERENCES alert_rules (id),
    opened_by       UUID REFERENCES users (id),          -- null when a rule opened it
    opened_at       TIMESTAMPTZ NOT NULL,
    acknowledged_at TIMESTAMPTZ,
    mitigated_at    TIMESTAMPTZ,
    resolved_at     TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ NOT NULL,
    version         BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_incidents_organization_number UNIQUE (organization_id, number),
    CONSTRAINT chk_incidents_severity CHECK (severity IN ('SEV1', 'SEV2', 'SEV3', 'SEV4')),
    CONSTRAINT chk_incidents_status CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'INVESTIGATING', 'MITIGATED',
        'RESOLVED')),
    CONSTRAINT chk_incidents_source CHECK (source IN ('MANUAL', 'METRIC_RULE')),
    CONSTRAINT chk_incidents_source_rule CHECK ((source = 'METRIC_RULE') = (alert_rule_id IS NOT NULL)),
    CONSTRAINT chk_incidents_resolved CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL))
);
-- One unresolved incident per rule: a still-breaching metric must not open a new one per sample.
CREATE UNIQUE INDEX uq_incidents_unresolved_rule ON incidents (alert_rule_id) WHERE status <> 'RESOLVED';
-- Keyset listings, newest first (ADR-012): all, and unresolved only.
CREATE INDEX idx_incidents_project_opened ON incidents (project_id, opened_at, id);
CREATE INDEX idx_incidents_project_unresolved_opened ON incidents (project_id, opened_at, id)
    WHERE status <> 'RESOLVED';

-- The timeline: opening, every status change, notes. Append-only by the application.
CREATE TABLE incident_timeline (
    id           UUID PRIMARY KEY,
    incident_id  UUID NOT NULL REFERENCES incidents (id),
    kind         VARCHAR(20) NOT NULL,
    from_status  VARCHAR(20),
    to_status    VARCHAR(20),
    note         TEXT,
    metric_value NUMERIC(20, 6),
    actor_id     UUID REFERENCES users (id),
    occurred_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_incident_timeline_kind CHECK (kind IN ('OPENED', 'STATUS_CHANGED', 'NOTE')),
    CONSTRAINT chk_incident_timeline_note CHECK (note IS NULL OR char_length(note) BETWEEN 1 AND 5000)
);
CREATE INDEX idx_incident_timeline_incident_occurred ON incident_timeline (incident_id, occurred_at, id);
