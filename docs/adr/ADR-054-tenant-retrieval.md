# ADR-054 - Retrieval (RAG) over issues, partitioned by tenant, in PostgreSQL

**Status:** Accepted
**Date:** 2026-11-26

## Context

ROADMAP 10.3: retrieval over tenant data. ADR-049 rule 5 fixed the security
model in advance:
- the index is partitioned by tenant;
- the filter comes from the access check, never from the question;
- visibility (private projects, trash) is re-checked at retrieval, not
  trusted from index time.

ADR-053 added word search. Retrieval adds the other half: "users cannot sign
in" should find "Login page times out" even though they share no word.

Constraints:
- **Tenant data must not leave the infrastructure.** Only the local provider
  exists (ADR-049).
- **The model is slow.** It takes seconds, and a model call must never hold a
  database transaction or connection (ADR-023, ADR-052).
- **Delivery is at least once and unordered** (ADR-025).

## Decision

### Where the vectors live: PostgreSQL + pgvector
- **Table:** `issue_embeddings` (V30), one row per issue.
- **Columns:**
  - `organization_id` and `project_id`, written once from the issue's project
    in the database, never from an event or a client;
  - an untyped `vector` column, plus the `model` that made it.
- **Rejected: a separate vector database.** It would need its own tenant
  isolation, credentials and backups. It would also be a second place where
  "which tenant does this row belong to" can go wrong. In Postgres the tenant
  filter sits in the same statement, next to foreign keys to `issues`,
  `projects` and `organizations`.
- **Image change:** `pgvector/pgvector:0.8.1-pg16` replaces
  `postgres:16-alpine` in compose, Testcontainers and the operational harness.
  - It is Debian (glibc); alpine is musl. The two sort text differently, so an
    existing alpine data directory must NOT be reused: text btree indexes
    would be silently inconsistent.
  - Compose therefore uses a new volume. Moving data is a dump and restore:
    see `docs/operations/ai.md`.

### Exact search inside one project, no ANN index
- **Query:**
  `WHERE organization_id = :scope_org AND project_id = :scope_project AND model = :model ORDER BY embedding <=> :q LIMIT k`.
  - It goes through the btree `(project_id, model)`.
  - Only that project's rows are ever compared.
- **Rejected for now: HNSW / IVFFlat.** An approximate index searches first
  and filters by tenant after. It then silently returns fewer than `k` hits,
  or hits from a neighbourhood dominated by other tenants. pgvector 0.8's
  iterative scans soften this but do not remove it. Exact search has perfect
  recall and the tenant filter comes first by construction.
- **Measured** (warm cache; one project of 10,000 768-dimension vectors in a
  table of 100,000, `pgvector/pgvector:0.8.1-pg16`):
  - about 80 ms with default storage, because the 3 KB vectors are TOASTed;
  - about 8 ms with `STORAGE MAIN`, which V30 sets: inline while it fits,
    out of line only when it must (above about 2,000 dimensions).
  - `PLAIN` was rejected: a vector larger than a page could not be stored at
    all.
- **Revisit when** a single project passes about 50,000 issues: per-project
  partial HNSW indexes, or partitioning by organization.
- **Guard:** an EXPLAIN test with 5,000 other-tenant
  vectors asserts the project index is used and nothing is sequentially
  scanned.

### Indexing: queue in the transaction, model outside it
1. **`IssueIndexConsumer`** (outbox, ADR-025) runs in the relay's transaction
   and only upserts a row as pending:
   - triggers: `IssueCreated`, a title or description change in
     `IssueUpdated`, and `IssueTrashChanged`;
   - trash deletes the row; restore queues it again;
   - it never calls the model.
2. **`IssueIndexer`** (worker role only) runs on its own thread, never Spring's
   shared scheduler, where the relay runs. Steps:
   - **claim** pending rows for a lease (`FOR UPDATE SKIP LOCKED`, one
     statement);
   - **read the CURRENT text** through `IssueDirectory`; trashed or gone means
     drop the row;
   - **embed** with no transaction;
   - **store** only `WHERE revision = :claimed`. Revisions come from one
     sequence, so an edit during the model call, or a trash and restore,
     always changes the revision. A stale vector can never overwrite a newer
     pending state.
   - **Failure:** exponential backoff from 30 s to 1 h, without blocking the
     other rows.
3. **Catch-up sweep**, bounded per run and once per process start:
   - queues issues that have no row (created before retrieval was enabled),
     by keyset over issue ids;
   - re-queues vectors made by another model. Until they are re-made, the
     `model` filter keeps them out of every query.

The index is derived data. Losing the table loses nothing, because the sweep
rebuilds it.

### Retrieval: `find_related_issues`
- **An assistant tool** (ADR-050) with `text` (up to 500 characters) and
  `limit` (1-10). No id or scope argument.
- **Offered only when** `nexus.ai.rag.enabled=true`. If it is not offered,
  calling it is `unknown_tool`.
- **Steps:**
  - embed the text with no transaction;
  - `nearest` in the scope's organization and project, with twice the limit,
    leaving room for hits the re-check drops;
  - re-read every hit with `IssueSummaryQuery.byIds` and the CALLER's access.
    Trashed issues, other projects' issues and a project the caller cannot
    see are dropped (boolean checks, no caught exceptions).
- **Result:** keys and summaries with `similarity = 1 - cosine distance`.
  - A zero vector (NaN distance) matches nothing.
  - An embedding failure is a tool error (`unavailable`). The question goes on
    without it.

### Configuration
- **Switch:** `nexus.ai.rag.enabled` (`NEXUS_AI_RAG`, default false).
  - `true` requires `nexus.ai.provider=ollama`; startup fails otherwise.
  - It also needs `ollama pull nomic-embed-text`.
- **Task prefixes:** the `search_document:` / `search_query:` prefixes for
  `nomic-embed-text` are configurable per model.
- **Input bound:** 8,000 characters per document leave the process; Ollama
  truncates to the model's context on top.

## Consequences
- **Two layers, each tested on its own:**
  - the SQL tenant filter, via an identical vector in another tenant;
  - the re-check, given another tenant's id directly.
  - Mutation testing removed each layer separately and each removal was
    caught.
- **Postgres needs the extension.** Creating it needs a superuser or the
  managed provider's equivalent role. This is a deployment requirement now,
  even with retrieval off: V30 creates the extension unconditionally, so the
  schema is the same everywhere.
- **Metrics:**
  - `nexus.ai.embeddings{model,purpose,outcome}` (timer);
  - `nexus.ai.index.updates{outcome=indexed|changed|gone|failed}`.
  - No ids or text as tags. Logs carry issue ids and failure reasons only.
- **Not indexed yet:** comments, incidents, deployments. Each would be a new
  row type with its own visibility re-check, and needs its own decision.
- **Known gap:** the queue has no gauge for its depth. Measuring it would scan
  the table on a schedule. For now:
  `SELECT count(*) FROM issue_embeddings WHERE pending_since IS NOT NULL` (ops doc).
