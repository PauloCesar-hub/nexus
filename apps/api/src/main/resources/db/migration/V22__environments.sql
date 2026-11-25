-- ROADMAP 8.1 / ADR-038: deployment environments, per project.
-- organization_id is copied from the project at creation (projects never move):
-- deployment workers and consumers (8.2/8.3) stay inside one tenant without
-- reading the project first (ADR-022).
CREATE TABLE environments (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    project_id      UUID NOT NULL REFERENCES projects (id),
    name            VARCHAR(40) NOT NULL,
    tier            VARCHAR(20) NOT NULL,
    archived_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT NOT NULL DEFAULT 0,
    -- Archived ones keep their name: restore it instead of re-creating it.
    -- Also serves "environments of a project" (leading project_id).
    CONSTRAINT uq_environments_project_name UNIQUE (project_id, name),
    CONSTRAINT chk_environments_name CHECK (name ~ '^[a-z0-9][a-z0-9-]{0,39}$'),
    CONSTRAINT chk_environments_tier CHECK (tier IN ('DEVELOPMENT', 'STAGING', 'PRODUCTION'))
);

CREATE INDEX idx_environments_organization ON environments (organization_id);
