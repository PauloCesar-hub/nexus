-- ROADMAP 8.5 / ADR-042: automations - trigger -> condition -> action, closed enums.
CREATE TABLE automations (
    id                       UUID PRIMARY KEY,
    organization_id          UUID NOT NULL REFERENCES organizations (id),
    project_id               UUID NOT NULL REFERENCES projects (id),
    name                     VARCHAR(100) NOT NULL,
    trigger_type             VARCHAR(30) NOT NULL,
    condition_statuses       VARCHAR(100),              -- DEPLOYMENT_FINISHED: comma-separated, sorted
    condition_environment_id UUID REFERENCES environments (id),
    condition_min_severity   VARCHAR(4),                -- INCIDENT_OPENED: SEV1 (most severe) .. SEV4
    action_type              VARCHAR(30) NOT NULL,
    action_severity          VARCHAR(4),                -- OPEN_INCIDENT
    action_note              TEXT,                      -- ADD_INCIDENT_NOTE: plain text, verbatim
    enabled                  BOOLEAN NOT NULL DEFAULT true,
    created_by               UUID NOT NULL REFERENCES users (id),
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    version                  BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_automations_trigger CHECK (trigger_type IN ('DEPLOYMENT_FINISHED', 'INCIDENT_OPENED')),
    CONSTRAINT chk_automations_action CHECK (action_type IN ('OPEN_INCIDENT', 'ADD_INCIDENT_NOTE')),
    -- Each trigger allows exactly one action, with its parameter (ADR-042).
    CONSTRAINT chk_automations_pairing CHECK (
        (trigger_type = 'DEPLOYMENT_FINISHED' AND action_type = 'OPEN_INCIDENT' AND action_severity IS NOT NULL
            AND action_note IS NULL AND condition_min_severity IS NULL)
        OR (trigger_type = 'INCIDENT_OPENED' AND action_type = 'ADD_INCIDENT_NOTE' AND action_note IS NOT NULL
            AND action_severity IS NULL AND condition_statuses IS NULL AND condition_environment_id IS NULL)),
    CONSTRAINT chk_automations_severities CHECK (
        (action_severity IS NULL OR action_severity IN ('SEV1', 'SEV2', 'SEV3', 'SEV4'))
        AND (condition_min_severity IS NULL OR condition_min_severity IN ('SEV1', 'SEV2', 'SEV3', 'SEV4'))),
    CONSTRAINT chk_automations_note CHECK (action_note IS NULL OR char_length(action_note) BETWEEN 1 AND 2000)
);
-- What fires for an event: the enabled automations of its project for its trigger.
CREATE INDEX idx_automations_project_trigger ON automations (project_id, trigger_type) WHERE enabled;

-- One run per (automation, event): the claim that makes actions exactly-once on at-least-once delivery.
CREATE TABLE automation_runs (
    id            UUID PRIMARY KEY,
    automation_id UUID NOT NULL REFERENCES automations (id),
    event_id      UUID NOT NULL,
    outcome       VARCHAR(20) NOT NULL,
    reason        VARCHAR(40),
    incident_id   UUID REFERENCES incidents (id),
    occurred_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_automation_runs_automation_event UNIQUE (automation_id, event_id),
    CONSTRAINT chk_automation_runs_outcome CHECK (outcome IN ('DONE', 'SKIPPED'))
);
-- Keyset listing "runs of an automation, newest first" (ADR-012).
CREATE INDEX idx_automation_runs_automation_occurred ON automation_runs (automation_id, occurred_at, id);

-- Incidents opened by an automation say which one (ADR-042).
ALTER TABLE incidents ADD COLUMN automation_id UUID REFERENCES automations (id);
ALTER TABLE incidents DROP CONSTRAINT chk_incidents_source;
ALTER TABLE incidents ADD CONSTRAINT chk_incidents_source
    CHECK (source IN ('MANUAL', 'METRIC_RULE', 'AUTOMATION'));
ALTER TABLE incidents ADD CONSTRAINT chk_incidents_source_automation
    CHECK ((source = 'AUTOMATION') = (automation_id IS NOT NULL));
