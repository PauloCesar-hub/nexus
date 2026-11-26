package com.nexus.api.ai.infrastructure.persistence;

import com.nexus.api.ai.domain.model.IndexClaim;
import com.nexus.api.ai.domain.model.IndexHit;
import com.nexus.api.ai.domain.model.IndexTarget;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * {@link IssueEmbeddingIndex} on {@code issue_embeddings} (V30, ADR-054) with pgvector. Every
 * statement is a single autocommit statement or joins the caller's transaction; none waits on
 * anything but the database. Vectors travel as pgvector text literals ({@code [1.0,2.0]}).
 */
@Repository
public class IssueEmbeddingIndexAdapter implements IssueEmbeddingIndex {

    private final JdbcTemplate jdbc;

    public IssueEmbeddingIndexAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void markPending(IndexTarget target) {
        // The tenant columns are written once, from the issue: issues never change project.
        jdbc.update("""
                INSERT INTO issue_embeddings (issue_id, organization_id, project_id, pending_since)
                VALUES (?, ?, ?, now())
                ON CONFLICT (issue_id) DO UPDATE
                SET pending_since = COALESCE(issue_embeddings.pending_since, now()),
                    revision = nextval('issue_embedding_revisions'),
                    lease_until = NULL,
                    attempts = 0
                """, target.issueId(), target.organizationId(), target.projectId());
    }

    @Override
    public void remove(UUID issueId) {
        jdbc.update("DELETE FROM issue_embeddings WHERE issue_id = ?", issueId);
    }

    @Override
    public int addMissing(List<IndexTarget> targets) {
        if (targets.isEmpty()) {
            return 0;
        }
        int[][] counts = jdbc.batchUpdate("""
                INSERT INTO issue_embeddings (issue_id, organization_id, project_id, pending_since)
                VALUES (?, ?, ?, now())
                ON CONFLICT (issue_id) DO NOTHING
                """, targets, targets.size(), (ps, t) -> {
            ps.setObject(1, t.issueId());
            ps.setObject(2, t.organizationId());
            ps.setObject(3, t.projectId());
        });
        int added = 0;
        for (int[] batch : counts) {
            for (int c : batch) {
                added += Math.max(c, 0);
            }
        }
        return added;
    }

    @Override
    public int markOtherModelsPending(String model, int limit) {
        // The old vector stays until the new one replaces it; retrieval ignores it (model filter).
        return jdbc.update("""
                UPDATE issue_embeddings
                SET pending_since = now(), revision = nextval('issue_embedding_revisions'),
                    lease_until = NULL, attempts = 0
                WHERE issue_id IN (SELECT issue_id FROM issue_embeddings
                                   WHERE embedding IS NOT NULL AND model <> ? AND pending_since IS NULL
                                   LIMIT ?)
                """, model, limit);
    }

    @Override
    public List<IndexClaim> claim(int limit, Duration lease) {
        return jdbc.query("""
                UPDATE issue_embeddings e
                SET lease_until = now() + make_interval(secs => ?)
                WHERE e.issue_id IN (SELECT issue_id FROM issue_embeddings
                                     WHERE pending_since IS NOT NULL
                                       AND (lease_until IS NULL OR lease_until < now())
                                     ORDER BY pending_since
                                     LIMIT ?
                                     FOR UPDATE SKIP LOCKED)
                RETURNING e.issue_id, e.revision, e.attempts
                """, (rs, n) -> new IndexClaim(rs.getObject(1, UUID.class), rs.getLong(2), rs.getInt(3)),
                lease.toMillis() / 1000.0, limit);
    }

    @Override
    public boolean store(UUID issueId, long revision, String model, float[] embedding) {
        return jdbc.update("""
                UPDATE issue_embeddings
                SET embedding = ?::vector, model = ?, indexed_at = now(),
                    pending_since = NULL, lease_until = NULL, attempts = 0
                WHERE issue_id = ? AND revision = ?
                """, literal(embedding), model, issueId, revision) == 1;
    }

    @Override
    public void retryLater(UUID issueId, long revision, Duration backoff) {
        jdbc.update("""
                UPDATE issue_embeddings
                SET attempts = attempts + 1, lease_until = now() + make_interval(secs => ?)
                WHERE issue_id = ? AND revision = ?
                """, backoff.toMillis() / 1000.0, issueId, revision);
    }

    @Override
    public void forget(UUID issueId, long revision) {
        jdbc.update("DELETE FROM issue_embeddings WHERE issue_id = ? AND revision = ?", issueId, revision);
    }

    @Override
    public List<IndexHit> nearest(UUID organizationId, UUID projectId, String model, float[] query, int limit) {
        // Tenant filter first, then exact distances: only this project's rows are ever compared.
        // vector_dims: a model re-pulled under the same name with another size is skipped, not an error.
        return jdbc.query("""
                SELECT issue_id, embedding <=> ?::vector AS distance
                FROM issue_embeddings
                WHERE organization_id = ? AND project_id = ? AND model = ?
                  AND embedding IS NOT NULL AND vector_dims(embedding) = ?
                ORDER BY distance, issue_id
                LIMIT ?
                """, (rs, n) -> new IndexHit(rs.getObject(1, UUID.class), rs.getDouble(2)),
                literal(query), organizationId, projectId, model, query.length, limit);
    }

    static String literal(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 12).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (!Float.isFinite(vector[i])) {
                throw new IllegalArgumentException("vector values must be finite");
            }
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}
