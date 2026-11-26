package com.nexus.api.ai.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.ai.domain.model.IndexTarget;
import com.nexus.api.ai.domain.model.IndexClaim;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.query.IssueDirectory;
import com.nexus.api.issue.application.query.IssueLocation;
import com.nexus.api.issue.application.query.IssueText;
import com.nexus.api.project.application.query.ProjectDirectory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The indexer's decisions (ADR-054): current text, revision-checked store, backoff, catch-up. */
class IssueIndexerTest {

    private final IssueEmbeddingIndex index = mock(IssueEmbeddingIndex.class);
    private final IssueDirectory issues = mock(IssueDirectory.class);
    private final ProjectDirectory projects = mock(ProjectDirectory.class);
    private final EmbeddingModel embeddings = mock(EmbeddingModel.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final UUID issue = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private IssueIndexer indexer;

    @BeforeEach
    void setUp() {
        when(embeddings.enabled()).thenReturn(true);
        when(embeddings.model()).thenReturn("m1");
        indexer = new IssueIndexer(index, issues, projects, embeddings, meters, 2, Duration.ofMinutes(10));
    }

    private double count(String outcome) {
        return meters.counter("nexus.ai.index.updates", "outcome", outcome).count();
    }

    @Test
    void embedsTheCurrentTextAndStoresItUnderTheClaimedRevision() {
        float[] vector = {0.1f, 0.2f};
        when(index.claim(2, Duration.ofMinutes(10))).thenReturn(List.of(new IndexClaim(issue, 7, 0)));
        when(issues.textOf(issue)).thenReturn(Optional.of(new IssueText(issue, project, "Login slow", "9 s")));
        when(embeddings.embed("Login slow\n\n9 s", EmbeddingModel.Purpose.DOCUMENT)).thenReturn(vector);
        when(index.store(issue, 7, "m1", vector)).thenReturn(true);

        assertThat(indexer.indexBatch()).isEqualTo(1);

        verify(index).store(issue, 7, "m1", vector);
        assertThat(count("indexed")).isEqualTo(1);
    }

    @Test
    void anEditDuringTheModelCallIsCountedAndLeftPending() {
        when(index.claim(anyInt(), any())).thenReturn(List.of(new IndexClaim(issue, 7, 0)));
        when(issues.textOf(issue)).thenReturn(Optional.of(new IssueText(issue, project, "t", null)));
        when(embeddings.embed("t", EmbeddingModel.Purpose.DOCUMENT)).thenReturn(new float[] {1});
        when(index.store(eq(issue), eq(7L), any(), any())).thenReturn(false);

        indexer.indexBatch();

        assertThat(count("changed")).isEqualTo(1);
        verify(index, never()).forget(any(), anyLong());
    }

    @Test
    void aTrashedOrMissingIssueIsDroppedWithoutCallingTheModel() {
        when(index.claim(anyInt(), any())).thenReturn(List.of(new IndexClaim(issue, 7, 0)));
        when(issues.textOf(issue)).thenReturn(Optional.empty());

        indexer.indexBatch();

        verify(index).forget(issue, 7);
        verify(embeddings, never()).embed(any(), any());
        assertThat(count("gone")).isEqualTo(1);
    }

    @Test
    void aFailedModelCallBacksOffAndTheOtherRowsStillRun() {
        UUID other = UUID.randomUUID();
        when(index.claim(anyInt(), any())).thenReturn(List.of(new IndexClaim(issue, 7, 3), new IndexClaim(other, 8, 0)));
        when(issues.textOf(issue)).thenReturn(Optional.of(new IssueText(issue, project, "a", null)));
        when(issues.textOf(other)).thenReturn(Optional.of(new IssueText(other, project, "b", null)));
        when(embeddings.embed("a", EmbeddingModel.Purpose.DOCUMENT)).thenThrow(new AiUnavailableException("timeout", null));
        when(embeddings.embed("b", EmbeddingModel.Purpose.DOCUMENT)).thenReturn(new float[] {1});
        when(index.store(eq(other), eq(8L), any(), any())).thenReturn(true);

        indexer.indexBatch();

        verify(index).retryLater(issue, 7, Duration.ofSeconds(240));
        verify(index).store(eq(other), eq(8L), eq("m1"), any());
        assertThat(count("failed")).isEqualTo(1);
    }

    @Test
    void backoffDoublesFromThirtySecondsUpToAnHour() {
        assertThat(IssueIndexer.backoff(0)).isEqualTo(Duration.ofSeconds(30));
        assertThat(IssueIndexer.backoff(1)).isEqualTo(Duration.ofSeconds(60));
        assertThat(IssueIndexer.backoff(6)).isEqualTo(Duration.ofMinutes(32));
        assertThat(IssueIndexer.backoff(7)).isEqualTo(Duration.ofHours(1));
        assertThat(IssueIndexer.backoff(Integer.MAX_VALUE)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void offMeansNothingIsClaimedOrSwept() {
        when(embeddings.enabled()).thenReturn(false);

        assertThat(indexer.indexBatch()).isZero();
        assertThat(indexer.sweep()).isZero();
        indexer.sweepAll();   // returns instead of spinning

        verify(index, never()).claim(anyInt(), any());
        verify(issues, never()).activeAfter(any(), anyInt());
    }

    @Test
    void theBackfillPagesByIdWithTheTenantFromTheProjectAndThenStops() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID org = UUID.randomUUID();
        when(projects.organizationIdOf(project)).thenReturn(Optional.of(org));
        // page size = batch x 10 = 20; a short page ends the pass
        when(issues.activeAfter(null, 20)).thenReturn(List.of(new IssueLocation(a, project), new IssueLocation(b,
                project)));
        when(index.addMissing(any())).thenReturn(2);

        indexer.sweepAll();
        indexer.sweep();   // pass done: no second scan

        verify(index).addMissing(List.of(new IndexTarget(a, org, project),
                new IndexTarget(b, org, project)));
        verify(issues).activeAfter(null, 20);
        verify(projects).organizationIdOf(project);   // once per project, not per issue
        verify(index).markOtherModelsPending("m1", 20);
    }

    @Test
    void aFullBackfillPageContinuesAfterItsLastId() {
        List<IssueLocation> full = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            full.add(new IssueLocation(UUID.randomUUID(), project));
        }
        when(projects.organizationIdOf(project)).thenReturn(Optional.of(UUID.randomUUID()));
        when(issues.activeAfter(null, 20)).thenReturn(full);
        when(issues.activeAfter(full.getLast().issueId(), 20)).thenReturn(List.of());

        indexer.sweepAll();

        verify(issues).activeAfter(full.getLast().issueId(), 20);
    }

    @Test
    void theDocumentIsTheTitleAloneWithoutADescription() {
        assertThat(IssueIndexer.document(new IssueText(issue, project, "T", null))).isEqualTo("T");
        assertThat(IssueIndexer.document(new IssueText(issue, project, "T", "  "))).isEqualTo("T");
        assertThat(IssueIndexer.document(new IssueText(issue, project, "T", "D"))).isEqualTo("T\n\nD");
    }

    @Test
    void aQueueThatNeverEmptiesStopsAfterTheBatchBound() {
        // e.g. a lease that does not hold: the same failing row comes back on every claim
        when(index.claim(anyInt(), any())).thenReturn(List.of(new IndexClaim(issue, 7, 0)));
        when(issues.textOf(issue)).thenReturn(Optional.empty());

        assertThat(indexer.indexAvailable(3)).isEqualTo(3);
        verify(index, org.mockito.Mockito.times(3)).claim(anyInt(), any());
    }
}
