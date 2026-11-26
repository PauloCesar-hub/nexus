-- ROADMAP (owner request) / ADR-053: full-text search over issue titles and descriptions.
--
-- 'simple' configuration: no stemming, no stop words - tenants write in many languages, and
-- a wrong-language stemmer silently misses words. Prefix and phrase search come from
-- websearch_to_tsquery ("checkout error", -flaky, "or").
--
-- Both functions are IMMUTABLE SQL functions, so PostgreSQL inlines them: the index
-- expression and the query's expression are the same tree, and the index is usable.
CREATE EXTENSION IF NOT EXISTS btree_gin;

CREATE FUNCTION issue_search_document(title TEXT, description TEXT) RETURNS tsvector
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
    RETURN to_tsvector('simple'::regconfig, coalesce(title, '') || ' ' || coalesce(description, ''));

CREATE FUNCTION issue_text_matches(title TEXT, description TEXT, query TEXT) RETURNS boolean
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
    RETURN issue_search_document(title, description) @@ websearch_to_tsquery('simple'::regconfig, query);

-- project_id first (btree_gin): the search stays inside the tenant's project IN the index,
-- never "all matching issues of every tenant, then filter". Trash excluded, like listings.
CREATE INDEX ix_issues_text_search ON issues
    USING gin (project_id, issue_search_document(title, description))
    WHERE deleted_at IS NULL;
