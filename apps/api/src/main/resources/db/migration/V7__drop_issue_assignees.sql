-- ROADMAP 2.4 / ADR-015: one assignee per issue, stored in issues.assignee_id
-- (indexed, used by the listing filter). issue_assignees was never used by any
-- code path (ADR-006: no structure without a code path). Multiple assignees
-- later = a new table filled from issues.assignee_id, one row per issue.
DROP TABLE issue_assignees;
