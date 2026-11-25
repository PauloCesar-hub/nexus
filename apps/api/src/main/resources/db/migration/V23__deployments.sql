-- ROADMAP 8.2 / ADR-039: the deployment engine.
CREATE TABLE deployments (
    id                 UUID PRIMARY KEY,
    organization_id    UUID NOT NULL REFERENCES organizations (id),
    project_id         UUID NOT NULL REFERENCES projects (id),
    environment_id     UUID NOT NULL REFERENCES environments (id),
    release            VARCHAR(100) NOT NULL,
    status             VARCHAR(20) NOT NULL,
    failed_step        VARCHAR(20),
    rollback_target_id UUID REFERENCES deployments (id),
    requested_by       UUID NOT NULL REFERENCES users (id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at         TIMESTAMPTZ,
    finished_at        TIMESTAMPTZ,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    version            BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_deployments_status CHECK (status IN ('QUEUED', 'BUILDING', 'TESTING', 'DEPLOYING', 'VERIFYING',
        'ROLLING_BACK', 'SUCCEEDED', 'FAILED', 'ROLLED_BACK', 'ROLLBACK_FAILED', 'CANCELLED')),
    CONSTRAINT chk_deployments_failed_step CHECK (failed_step IN ('BUILD', 'TEST', 'DEPLOY', 'VERIFY', 'ROLLBACK')),
    CONSTRAINT chk_deployments_release CHECK (release ~ '^[A-Za-z0-9][A-Za-z0-9._+-]{0,99}$'),
    CONSTRAINT chk_deployments_finished CHECK ((finished_at IS NULL) = (status IN ('QUEUED', 'BUILDING', 'TESTING',
        'DEPLOYING', 'VERIFYING', 'ROLLING_BACK')))
);

-- At most ONE deployment in flight per environment: the database decides, not a pre-check.
CREATE UNIQUE INDEX uq_deployments_active_environment ON deployments (environment_id)
    WHERE status IN ('QUEUED', 'BUILDING', 'TESTING', 'DEPLOYING', 'VERIFYING', 'ROLLING_BACK');
-- Keyset listing "deployments of an environment, newest first" (ADR-012).
CREATE INDEX idx_deployments_environment_created ON deployments (environment_id, created_at, id);
-- "What do we roll back to?": the environment's latest successful deployment.
CREATE INDEX idx_deployments_environment_succeeded ON deployments (environment_id, finished_at)
    WHERE status = 'SUCCEEDED';

-- The timeline: every state change, in order. Written in the same transaction as the change.
CREATE TABLE deployment_transitions (
    id            BIGSERIAL PRIMARY KEY,
    deployment_id UUID NOT NULL REFERENCES deployments (id),
    from_status   VARCHAR(20),
    to_status     VARCHAR(20) NOT NULL,
    occurred_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_deployment_transitions_deployment ON deployment_transitions (deployment_id, id);
