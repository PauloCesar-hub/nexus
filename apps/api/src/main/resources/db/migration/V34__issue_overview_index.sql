-- ADR-069: issue totals by status over every project a caller can see. With it, counting 100,000
-- issues is an index-only scan (about 10 ms instead of 116 ms, on 1,000,000 issues).
CREATE INDEX CONCURRENTLY idx_issues_project_status ON issues (project_id, status) WHERE deleted_at IS NULL;
