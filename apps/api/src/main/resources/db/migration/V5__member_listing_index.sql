-- ROADMAP 2.2 / ADR-012: GET /organizations/{id}/members pages by (created_at, id)
-- inside one organization. The single-column index becomes a redundant prefix.
CREATE INDEX idx_org_members_org_created ON organization_members (organization_id, created_at, id);
DROP INDEX idx_org_members_org;
