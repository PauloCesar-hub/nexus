-- ROADMAP 8.4 / ADR-041: teams inside an organization.
CREATE TABLE teams (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    name            VARCHAR(100) NOT NULL,
    slug            VARCHAR(40) NOT NULL,
    description     VARCHAR(1000),
    archived_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    version         BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_teams_organization_slug UNIQUE (organization_id, slug),
    CONSTRAINT chk_teams_slug CHECK (slug ~ '^[a-z0-9][a-z0-9-]{0,39}$')
);
-- Keyset listing "teams of an organization, oldest first" (ADR-012).
CREATE INDEX idx_teams_organization_created ON teams (organization_id, created_at, id);

-- A team member IS an organization membership: removing someone from the organization
-- removes them from its teams in the same transaction (the V19 pattern) - no consumer, no window.
CREATE TABLE team_members (
    team_id                UUID NOT NULL REFERENCES teams (id),
    user_id                UUID NOT NULL REFERENCES users (id),
    organization_member_id UUID NOT NULL REFERENCES organization_members (id) ON DELETE CASCADE,
    added_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (team_id, user_id)
);
CREATE INDEX idx_team_members_organization_member ON team_members (organization_member_id);
CREATE INDEX idx_team_members_user ON team_members (user_id);

-- Who may create, rename, archive teams and change their members: OWNER and ADMIN.
INSERT INTO permissions (code, description) VALUES
    ('team.manage', 'Create, rename and archive teams, and manage their members');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'team.manage'
WHERE r.name IN ('OWNER', 'ADMIN');
