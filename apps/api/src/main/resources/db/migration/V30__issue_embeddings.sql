-- ROADMAP 10.3 / ADR-054: retrieval over issues, partitioned by tenant.
--
-- Needs the pgvector extension in the server (image pgvector/pgvector:*-pg16). Creating it
-- needs a superuser or, on managed databases, the provider's equivalent role.
CREATE EXTENSION IF NOT EXISTS vector;

-- Revisions come from ONE sequence, never restart at 1: a row deleted (trash) and re-created
-- (restore) can never match the revision an old, slow indexer still holds.
CREATE SEQUENCE issue_embedding_revisions;

-- One row per issue that is, or must be, indexed. The vector is DERIVED data: losing the
-- table loses nothing (the backfill rebuilds it). It is never trusted for visibility - every
-- hit is re-read through the issue context with the caller's access (ADR-049 rule 5).
CREATE TABLE issue_embeddings (
    issue_id        UUID PRIMARY KEY REFERENCES issues (id) ON DELETE CASCADE,
    organization_id UUID NOT NULL REFERENCES organizations (id),
    project_id      UUID NOT NULL REFERENCES projects (id),
    -- Not null = the issue's text changed (or was never indexed) since the vector was made.
    pending_since   TIMESTAMPTZ,
    -- Bumped by every change: an indexer stores its vector only if the revision it read is
    -- still current, so text that changed during the model call is indexed again.
    revision        BIGINT NOT NULL DEFAULT nextval('issue_embedding_revisions'),
    -- An indexer has it until then; expired = anyone may take it again.
    lease_until     TIMESTAMPTZ,
    attempts        INT NOT NULL DEFAULT 0,
    -- Untyped vector: the dimension belongs to the model, and vectors of different models
    -- are never compared (every query filters on model).
    embedding       vector,
    model           TEXT,
    indexed_at      TIMESTAMPTZ,
    CONSTRAINT ck_issue_embeddings_model CHECK ((embedding IS NULL) = (model IS NULL)),
    CONSTRAINT ck_issue_embeddings_model_length CHECK (model IS NULL OR length(model) BETWEEN 1 AND 200),
    CONSTRAINT ck_issue_embeddings_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_issue_embeddings_revision CHECK (revision > 0)
);

-- Keep vectors IN the row while they fit (768 floats = 3 KB would otherwise be TOASTed):
-- exact search reads every vector of a project, and measured ~8 ms instead of ~80 ms for 10,000
-- vectors (ADR-054). MAIN, not PLAIN: a vector too large for a page still moves out of line.
ALTER TABLE issue_embeddings ALTER COLUMN embedding SET STORAGE MAIN;

-- Retrieval: exact nearest neighbours INSIDE one project (ADR-054 - no ANN index: it would
-- filter by tenant after the approximate search and silently return fewer hits).
CREATE INDEX ix_issue_embeddings_project ON issue_embeddings (project_id, model)
    WHERE embedding IS NOT NULL;

-- The indexer's queue: oldest pending first.
CREATE INDEX ix_issue_embeddings_pending ON issue_embeddings (pending_since)
    WHERE pending_since IS NOT NULL;
