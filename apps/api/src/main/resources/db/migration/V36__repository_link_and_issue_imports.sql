-- ADR-074: a project's repository link, and where each imported issue came from.
-- The link is validated by RepositoryUrl (the web client builds shell commands from it).
ALTER TABLE projects ADD COLUMN repository_url VARCHAR(300);

-- One row per imported issue: importing the same file again creates nothing. The row stays when
-- the issue goes to the trash, so a second import does not bring it back as a copy.
CREATE TABLE issue_import_refs (
    project_id  UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    source      VARCHAR(20) NOT NULL,
    external_id VARCHAR(300) NOT NULL,
    issue_id    UUID NOT NULL REFERENCES issues (id) ON DELETE CASCADE,
    imported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_issue_import_refs PRIMARY KEY (project_id, source, external_id),
    CONSTRAINT uq_issue_import_refs_issue UNIQUE (issue_id),
    CONSTRAINT chk_issue_import_refs_source CHECK (source IN ('GITHUB', 'GITLAB', 'CSV', 'NEXUS'))
);
