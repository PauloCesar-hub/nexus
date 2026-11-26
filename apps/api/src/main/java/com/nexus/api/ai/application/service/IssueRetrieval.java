package com.nexus.api.ai.application.service;

import com.nexus.api.ai.domain.model.IndexHit;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.query.IssueSummary;
import com.nexus.api.issue.application.query.IssueSummaryQuery;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Semantic search over the issues of the request's project (ROADMAP 10.3, ADR-049 rule 5,
 * ADR-054). The tenant filter comes from the server-fixed {@link AssistantScope}, never from
 * the text; every hit is then re-read through {@link IssueSummaryQuery#byIds} with the
 * CALLER's access - the index is never trusted for visibility (a trashed issue, or a project
 * the caller lost access to, is filtered here even if its vector is still there).
 *
 * <p>No transaction: the model call (seconds) holds no connection.
 */
@Service
public class IssueRetrieval {

    public static final int MAX_LIMIT = 10;
    public static final int MAX_TEXT = 500;
    /** Hits read from the index per hit returned: room for the ones the re-check drops. */
    static final int OVERFETCH = 2;

    private final EmbeddingModel embeddings;
    private final IssueEmbeddingIndex index;
    private final IssueSummaryQuery issues;

    public IssueRetrieval(EmbeddingModel embeddings, IssueEmbeddingIndex index, IssueSummaryQuery issues) {
        this.embeddings = embeddings;
        this.index = index;
        this.issues = issues;
    }

    public boolean enabled() {
        return embeddings.enabled();
    }

    /**
     * Up to {@code limit} visible issues of the scope's project closest in meaning to {@code text},
     * nearest first. Empty = the caller cannot see the project. Throws
     * {@link AiUnavailableException} when the model cannot embed the text.
     */
    public Optional<List<RelatedIssue>> related(AssistantScope scope, String text, int limit) {
        int bounded = Math.clamp(limit, 1, MAX_LIMIT);
        float[] query = embeddings.embed(text, EmbeddingModel.Purpose.QUERY);
        List<IndexHit> hits = index.nearest(scope.organizationId(), scope.projectId(),
                embeddings.model(), query, bounded * OVERFETCH);
        Optional<Map<UUID, IssueSummary>> visible = issues.byIds(scope.projectId(), scope.callerId(),
                hits.stream().map(IndexHit::issueId).toList());
        if (visible.isEmpty()) {
            return Optional.empty();
        }
        List<RelatedIssue> related = new ArrayList<>();
        for (IndexHit hit : hits) {
            IssueSummary summary = visible.get().get(hit.issueId());
            // NaN: a zero vector has no direction (pgvector's <=> is NaN) - it matches nothing.
            if (summary != null && !Double.isNaN(hit.distance()) && related.size() < bounded) {
                related.add(new RelatedIssue(Math.round((1 - hit.distance()) * 100) / 100.0, summary));
            }
        }
        return Optional.of(related);
    }
}
