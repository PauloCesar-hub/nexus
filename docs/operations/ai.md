# AI features - operations

Everything here is OFF by default. Tenant data never leaves the
infrastructure: the only provider is a local Ollama (ADR-049).

## Turning it on

| Variable | Default | Meaning |
|---|---|---|
| `NEXUS_AI_PROVIDER` | `none` | `ollama` enables the assistant (ADR-050) |
| `NEXUS_AI_OLLAMA_URL` | `http://localhost:11434` | from config only, never from a request |
| `NEXUS_AI_OLLAMA_MODEL` | `qwen2.5:0.5b` | chat model with tool calling |
| `NEXUS_AI_RAG` | `false` | `true` enables retrieval (`find_related_issues`, ADR-054); needs `NEXUS_AI_PROVIDER=ollama` or startup fails |
| `NEXUS_AI_EMBEDDING_MODEL` | `nomic-embed-text` | embedding model |
| `NEXUS_AI_EMBEDDING_DOCUMENT_PREFIX` / `_QUERY_PREFIX` | `search_document: ` / `search_query: ` | task prefixes; set both to empty for models that do not use them |

```bash
ollama pull qwen2.5:0.5b
ollama pull nomic-embed-text
NEXUS_AI_PROVIDER=ollama NEXUS_AI_RAG=true ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

## On your own machine

```bash
scripts/local-run.sh --ai   # can be used with --dashboards
```

- **The AI is off without `--ai`,** whatever `NEXUS_AI_*` variables your shell has.
- **It only uses the Ollama at 127.0.0.1:11434,** with `qwen2.5:0.5b` and `nomic-embed-text`. If
  Ollama or a model is missing, the script says so and stops. It never downloads a model.
- **The first start indexes every issue** in the background. This only writes to
  `issue_embeddings`, which is derived data.
- **To turn it off,** start Nexus again without `--ai`. The index stays, and nothing uses it.

**It is for help and tests, not for decisions.** The chat model is very small (0.4 GB). On
2026-12-01, through the web client (M1 Pro, 16 GB), it got **2 of 3 simple questions wrong**. It said
there were no open issues when there were three, and did not find an issue about login. It answered a
question about an unresolved incident correctly. Answers took 0.7 to 9.3 seconds. Three questions are
not a benchmark, and no larger model has been tested.

## Retrieval index (ADR-054)

- **Where it lives.** Vectors are stored in PostgreSQL (`issue_embeddings`,
  pgvector). The database image must ship the extension:
  `pgvector/pgvector:0.8.1-pg16`.
- **Who fills it.** Only worker instances index (`nexus.runtime.roles`
  includes `worker`), on a thread of their own:
  - pending rows are drained every 5 s;
  - a sweep every minute queues issues that have no vector yet, and vectors
    made by a previous model.
- **Changing the embedding model:** set the variable and restart. The sweep
  re-queues every vector. Until a row is re-made, retrieval ignores it (it
  never compares two models' vectors), so results thin out during the
  re-index instead of being wrong.
- **Turning retrieval off:** nothing is queued and the tool is not offered.
  Turning it on later catches up through the sweep.

Queue depth and failures:

```sql
SELECT count(*) FILTER (WHERE pending_since IS NOT NULL) AS pending,
       count(*) FILTER (WHERE attempts > 0)              AS failing,
       max(now() - pending_since)                        AS oldest_pending
FROM issue_embeddings;
```

Metrics:
- `nexus.ai.embeddings{model,purpose,outcome}`;
- `nexus.ai.index.updates{outcome=indexed|changed|gone|failed}`.

A steady `failed` count means the embedding model is missing or Ollama is
down. Rows back off up to 1 h each and are retried.

The table is derived data. If it is ever suspect, `TRUNCATE issue_embeddings`
and restart a worker: the sweep rebuilds it.

## Moving local data to the pgvector image

The compose database moved from `postgres:16-alpine` to the Debian-based
pgvector image, on a NEW volume (`nexus_postgres16_pgvector_data`).

Do NOT point the new image at the old volume:
- alpine (musl) and Debian (glibc) order text differently;
- the text indexes (unique e-mails, slugs) would be silently inconsistent.

The old volume `nexus_postgres_data` is left untouched.

**If the local data does not matter,** do nothing: the new database starts
empty and Flyway builds the schema.

**To keep it,** dump from the old image and restore into the new one:

```bash
docker compose stop postgres
# 1. dump with the OLD image on the OLD volume
docker run --rm -d --name nexus-old-pg -e POSTGRES_PASSWORD=x \
  -v nexus_nexus_postgres_data:/var/lib/postgresql/data postgres:16-alpine
sleep 5
docker exec nexus-old-pg pg_dump -U nexus -d nexus -Fc > /tmp/nexus.dump
docker stop nexus-old-pg
# 2. restore into the NEW database (before the API runs Flyway on it)
docker compose up -d postgres
docker exec -i nexus-postgres pg_restore -U nexus -d nexus --clean --if-exists < /tmp/nexus.dump
# 3. start the API: Flyway applies V30 (pgvector) on top
```

Check the volume name with `docker volume ls`. Compose prefixes it with the
project name (`nexus_`). When the new database is confirmed good, remove the
old volume with `docker volume rm nexus_nexus_postgres_data`.
