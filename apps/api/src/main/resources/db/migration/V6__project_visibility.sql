-- ROADMAP 2.3 / ADR-014: per-project visibility.
--   ORGANIZATION: every organization member sees the project and its issues
--   PRIVATE:      only project members, plus OWNER/ADMIN (project.manage)
--
-- Existing projects become ORGANIZATION (nobody silently loses access);
-- the column default then switches to PRIVATE: secure by default for any new
-- row (the application always sets it explicitly anyway).
ALTER TABLE projects ADD COLUMN visibility VARCHAR(20) NOT NULL DEFAULT 'ORGANIZATION';
ALTER TABLE projects ADD CONSTRAINT chk_projects_visibility CHECK (visibility IN ('ORGANIZATION', 'PRIVATE'));
ALTER TABLE projects ALTER COLUMN visibility SET DEFAULT 'PRIVATE';

INSERT INTO permissions (code, description) VALUES
    ('project.manage', 'See and manage every project, private ones included: visibility and project members');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'project.manage'
WHERE r.name IN ('OWNER', 'ADMIN');

-- Project member listing pages by (created_at, id); the single-column index
-- is a redundant prefix. The visibility check itself uses
-- uq_project_members_project_user (project_id, user_id).
CREATE INDEX idx_project_members_project_created ON project_members (project_id, created_at, id);
DROP INDEX idx_project_members_project;
