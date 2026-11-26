# ADR-053 - Full-text issue search in PostgreSQL, before RAG

**Status:** Accepted
**Date:** 2026-11-26

## Context

Issues could only be filtered by status, priority and assignee. The owner
asked for traditional text search before RAG (10.3):
- people need "find the checkout timeout issue";
- the assistant's `search_issues` (ADR-050) could not search by words at all.

Constraints:
- **Keyset pagination only** (ADR-012). Every listing needs an index and an
  EXPLAIN test.
- **Tenants write in many languages.**
- **A search must stay inside its project,** in the index as well as in the
  query.

## Decision
- **API:**
  - `GET /projects/{id}/issues?q=...`, combinable with the existing filters;
  - `search_issues` gains a `text` argument.
- **PostgreSQL full-text search** (V29):
  - `issue_search_document(title, description)` =
    `to_tsvector('simple', title || ' ' || description)`;
  - matched with `websearch_to_tsquery('simple', q)`.
- **`simple` configuration:** no stemming and no stop words.
  - A stemmer for the wrong language silently misses words. With `simple`,
    "deploy" does not find "deployment": predictable recall over clever
    recall.
  - Accents are not folded: `unaccent` is not IMMUTABLE, so it cannot sit in an
    index expression.
  - Language-aware or semantic search is what 10.3 (RAG) is for.
- **`websearch_to_tsquery`** gives users the syntax they know: `"a phrase"`,
  `-exclude` and `or`. It **never fails on input**, so any text is just text
  (tested with tsquery operators and SQL fragments).
- **The index is `gin (project_id, document) WHERE deleted_at IS NULL`**
  (`btree_gin`):
  - the project is part of the index, so a search never collects every
    tenant's matches and filters afterwards;
  - trash is excluded, like every listing (ADR-017).
- **Wiring the index to the query:**
  - Both functions are IMMUTABLE SQL functions. PostgreSQL inlines them, so the
    index expression and the query's `issue_text_matches(title, description, ?)`
    become the same tree.
  - JPQL calls the function through `function(...)`, so no `tsvector` column is
    mapped on the entity.
  - The EXPLAIN test seeds a realistic project (5,000 issues, 3 matching), with
    sequential scans allowed. It asserts that the planner itself picks
    `ix_issues_text_search`.
  - On a 4-row table the planner legitimately walked the `created_at` index
    instead. A plan on toy data proves nothing.
- **Ordering stays by time** (`sort`, keyset), not by relevance. Ranking breaks
  keyset pagination. Relevance-ranked retrieval is 10.3's job.
- **`q`:**
  - stripped;
  - blank means no filter;
  - at most 200 characters, otherwise 400 `invalid_request`, and the input is
    never echoed;
  - part of the cursor fingerprint, so a cursor is only valid for its own query
    (400 otherwise).
- **API contract** 1.0.0 → 1.1.0 (ADR-051): an addition, so a minor version.

## Consequences
- **Writes maintain one more GIN index per issue.** GIN updates are batched
  through the pending list (`fastupdate`, on by default), and issue writes are
  low-frequency.
- **Matches are on whole words only.** A typo does not match. Fuzzy matching
  (`pg_trgm`) can be added later on the same index pattern if users need it.
