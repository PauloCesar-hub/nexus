-- ROADMAP 2.1 / ADR-012: keyset pagination.
--
-- Listings filter by owner and page by (timestamp, id). A composite index in
-- that exact order lets Postgres seek straight to the cursor position and
-- read `limit + 1` rows, instead of scanning and sorting the owner's rows.
-- B-tree indexes are walked backwards just as well, so one index serves both
-- ascending and descending order.

CREATE INDEX idx_issues_project_created ON issues (project_id, created_at, id);
CREATE INDEX idx_issues_project_updated ON issues (project_id, updated_at, id);
CREATE INDEX idx_projects_org_created   ON projects (organization_id, created_at, id);

-- Now redundant: a left prefix of the composites above (still usable for the
-- foreign-key lookups they existed for). Fewer indexes = cheaper writes.
DROP INDEX idx_issues_project;
DROP INDEX idx_projects_org;
