-- ROADMAP 2.7 / ADR-018: human issue keys, <PROJECT_KEY>-<number> (e.g. NEXUS-123).
--
-- projects.next_issue_number is the per-project counter. Issue creation takes
-- the next number with ONE atomic statement in the same transaction as the
-- INSERT:  UPDATE projects SET next_issue_number = next_issue_number + 1
--          WHERE id = ? RETURNING next_issue_number - 1
-- The row lock serialises creations within one project only, and a rollback
-- gives the number back (no gaps from failed creations).

ALTER TABLE projects ADD COLUMN next_issue_number INT NOT NULL DEFAULT 1;
ALTER TABLE issues ADD COLUMN number INT;

-- Existing issues: numbered per project in creation order (trashed ones too:
-- numbers are never reused).
UPDATE issues i SET number = n.rn
FROM (SELECT id, row_number() OVER (PARTITION BY project_id ORDER BY created_at, id) AS rn FROM issues) n
WHERE i.id = n.id;

UPDATE projects p SET next_issue_number = coalesce(
    (SELECT max(i.number) + 1 FROM issues i WHERE i.project_id = p.id), 1);

ALTER TABLE issues ALTER COLUMN number SET NOT NULL;
ALTER TABLE issues ADD CONSTRAINT chk_issues_number_positive CHECK (number > 0);
-- Safety net behind the counter, and the index for key lookups.
ALTER TABLE issues ADD CONSTRAINT uq_issues_project_number UNIQUE (project_id, number);
ALTER TABLE projects ADD CONSTRAINT chk_projects_next_issue_number CHECK (next_issue_number > 0);
