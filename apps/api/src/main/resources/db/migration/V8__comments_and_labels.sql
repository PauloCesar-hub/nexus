-- ROADMAP 2.5 / ADR-016: comments and labels.

-- Comments are edited by their author while a moderator may delete them:
-- version-checked edits (ADR-002), and keyset listing per issue (ADR-012).
ALTER TABLE issue_comments ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
CREATE INDEX idx_issue_comments_issue_created ON issue_comments (issue_id, created_at, id);
DROP INDEX idx_issue_comments_issue;

-- "Bug" and "bug" must not coexist in one project: case-insensitive uniqueness.
ALTER TABLE issue_labels DROP CONSTRAINT uq_issue_labels_project_name;
CREATE UNIQUE INDEX uq_issue_labels_project_lower_name ON issue_labels (project_id, lower(name));
ALTER TABLE issue_labels ADD CONSTRAINT chk_issue_labels_color CHECK (color ~ '^#[0-9a-fA-F]{6}$');

-- Deleting a label cascades through its assignments: index the FK side.
CREATE INDEX idx_issue_label_assignments_label ON issue_label_assignments (label_id);
