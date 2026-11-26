package com.nexus.api.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.ai.domain.model.IndexHit;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.query.IssueSummary;
import com.nexus.api.issue.application.query.IssueSummaryQuery;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Retrieval takes its tenant from the scope and re-reads every hit with the caller's access (ADR-054). */
class IssueRetrievalTest {

    private final EmbeddingModel embeddings = mock(EmbeddingModel.class);
    private final IssueEmbeddingIndex index = mock(IssueEmbeddingIndex.class);
    private final IssueSummaryQuery issues = mock(IssueSummaryQuery.class);
    private final AssistantScope scope = new AssistantScope(UUID.randomUUID(), UUID.randomUUID(), "AST",
            UUID.randomUUID());
    private final float[] query = {1, 0};
    private IssueRetrieval retrieval;

    @BeforeEach
    void setUp() {
        when(embeddings.model()).thenReturn("m1");
        when(embeddings.embed("login", EmbeddingModel.Purpose.QUERY)).thenReturn(query);
        retrieval = new IssueRetrieval(embeddings, index, issues);
    }

    private static IssueSummary summary(String key) {
        return new IssueSummary(key, "t", null, "TODO", "LOW", null, UUID.randomUUID(), Instant.EPOCH, Instant.EPOCH);
    }

    @Test
    void searchesOnlyTheScopesTenantAndKeepsOnlyWhatTheCallerCanSeeNearestFirst() {
        UUID near = UUID.randomUUID();
        UUID hidden = UUID.randomUUID();   // e.g. trashed after it was indexed
        UUID far = UUID.randomUUID();
        when(index.nearest(scope.organizationId(), scope.projectId(), "m1", query, 4)).thenReturn(List.of(
                new IndexHit(near, 0.1), new IndexHit(hidden, 0.2), new IndexHit(far, 0.6)));
        Map<UUID, IssueSummary> visible = new LinkedHashMap<>();
        visible.put(far, summary("AST-3"));   // order from byIds must not matter
        visible.put(near, summary("AST-1"));
        when(issues.byIds(scope.projectId(), scope.callerId(), List.of(near, hidden, far)))
                .thenReturn(Optional.of(visible));

        List<RelatedIssue> related = retrieval.related(scope, "login", 2).orElseThrow();

        assertThat(related).extracting(r -> r.issue().key()).containsExactly("AST-1", "AST-3");
        assertThat(related).extracting(RelatedIssue::similarity).containsExactly(0.9, 0.4);
    }

    @Test
    void noAccessIsEmptyAndTheLimitIsBounded() {
        when(index.nearest(any(), any(), any(), any(), anyInt())).thenReturn(List.of());
        when(issues.byIds(any(), any(), any())).thenReturn(Optional.empty());

        assertThat(retrieval.related(scope, "login", 500)).isEmpty();
        verify(index).nearest(scope.organizationId(), scope.projectId(), "m1", query,
                IssueRetrieval.MAX_LIMIT * IssueRetrieval.OVERFETCH);
    }

    @Test
    void aZeroVectorMatchesNothing() {
        UUID id = UUID.randomUUID();
        when(index.nearest(any(), any(), any(), any(), anyInt())).thenReturn(List.of(new IndexHit(id, Double.NaN)));
        when(issues.byIds(any(), any(), any())).thenReturn(Optional.of(Map.of(id, summary("AST-1"))));

        assertThat(retrieval.related(scope, "login", 5).orElseThrow()).isEmpty();
    }
}
