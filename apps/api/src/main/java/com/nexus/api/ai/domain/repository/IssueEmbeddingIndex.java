package com.nexus.api.ai.domain.repository;

import com.nexus.api.ai.domain.model.IndexClaim;
import com.nexus.api.ai.domain.model.IndexHit;
import com.nexus.api.ai.domain.model.IndexTarget;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Vectors of issue text, one row per issue, partitioned by tenant (ROADMAP 10.3, ADR-054).
 *
 * <p>The index is a CACHE of derived data with a work queue in it: a row is "pending" when its
 * issue changed since the vector was made, and an indexer claims it for a lease, asks the
 * model WITHOUT a transaction and stores the vector only if nothing changed meanwhile
 * ({@code revision}). It is never trusted for visibility: callers re-read every hit.
 */
public interface IssueEmbeddingIndex {

    /** The issue's text changed or it was restored: (re)index it. Idempotent. */
    void markPending(IndexTarget target);

    /** The issue went to the trash: drop its vector (retrieval would filter it anyway). */
    void remove(UUID issueId);

    /** Rows that do not exist yet become pending; existing rows are left alone. Returns how many were added. */
    int addMissing(List<IndexTarget> targets);

    /** Vectors made by another model become pending, at most {@code limit} rows per call. */
    int markOtherModelsPending(String model, int limit);

    /** Up to {@code limit} pending rows nobody holds, oldest first, leased for {@code lease}. */
    List<IndexClaim> claim(int limit, Duration lease);

    /** Stores the vector if {@code revision} is still current. False = the issue changed meanwhile. */
    boolean store(UUID issueId, long revision, String model, float[] embedding);

    /** The model call failed: try again after {@code backoff}, unless the row changed meanwhile. */
    void retryLater(UUID issueId, long revision, Duration backoff);

    /** The issue is gone (trashed, or no longer exists): drop the row unless it changed meanwhile. */
    void forget(UUID issueId, long revision);

    /**
     * The {@code limit} vectors of THIS project and model closest to {@code query}, nearest
     * first - exact search, filtered on organization AND project before any distance is computed.
     */
    List<IndexHit> nearest(UUID organizationId, UUID projectId, String model, float[] query, int limit);
}
