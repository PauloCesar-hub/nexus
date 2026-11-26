package com.nexus.api.ai.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexus.api.ai.domain.model.IndexTarget;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.issue.application.event.IssueTrashChanged;
import com.nexus.api.issue.application.event.IssueUpdated;
import com.nexus.api.issue.application.query.IssueDirectory;
import com.nexus.api.issue.application.query.IssueText;
import com.nexus.api.project.application.query.ProjectDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What queues an issue for (re)indexing, and from where its tenant comes (ADR-054). */
class IssueIndexConsumerTest {

    private final IssueEmbeddingIndex index = mock(IssueEmbeddingIndex.class);
    private final IssueDirectory issues = mock(IssueDirectory.class);
    private final ProjectDirectory projects = mock(ProjectDirectory.class);
    private final EmbeddingModel embeddings = mock(EmbeddingModel.class);
    private final UUID issue = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final UUID org = UUID.randomUUID();
    private IssueIndexConsumer consumer;

    @BeforeEach
    void setUp() {
        when(embeddings.enabled()).thenReturn(true);
        when(issues.textOf(issue)).thenReturn(Optional.of(new IssueText(issue, project, "t", null)));
        when(projects.organizationIdOf(project)).thenReturn(Optional.of(org));
        consumer = new IssueIndexConsumer(index, issues, projects, embeddings);
    }

    @Test
    void aNewIssueIsQueuedWithTheTenantOfItsProjectNotOfTheEvent() {
        // The event names another project: the database's answer wins.
        consumer.consume(new IssueCreated(UUID.randomUUID(), issue, "t", Instant.now()), UUID.randomUUID());

        verify(index).markPending(new IndexTarget(issue, org, project));
    }

    @Test
    void onlyTextChangesRequeue() {
        consumer.consume(new IssueUpdated(issue, List.of("priority"), UUID.randomUUID(), Instant.now()),
                UUID.randomUUID());
        verify(index, never()).markPending(any());

        consumer.consume(new IssueUpdated(issue, List.of("priority", "description"), UUID.randomUUID(),
                Instant.now()), UUID.randomUUID());
        verify(index).markPending(new IndexTarget(issue, org, project));
    }

    @Test
    void trashRemovesAndRestoreRequeues() {
        consumer.consume(new IssueTrashChanged(issue, true, UUID.randomUUID(), Instant.now()), UUID.randomUUID());
        verify(index).remove(issue);

        consumer.consume(new IssueTrashChanged(issue, false, UUID.randomUUID(), Instant.now()), UUID.randomUUID());
        verify(index).markPending(new IndexTarget(issue, org, project));
    }

    @Test
    void anIssueAlreadyTrashedWhenTheEventArrivesIsNotQueued() {
        when(issues.textOf(issue)).thenReturn(Optional.empty());

        consumer.consume(new IssueCreated(project, issue, "t", Instant.now()), UUID.randomUUID());

        verify(index, never()).markPending(any());
    }

    @Test
    void retrievalOffQueuesNothing() {
        when(embeddings.enabled()).thenReturn(false);

        consumer.consume(new IssueCreated(project, issue, "t", Instant.now()), UUID.randomUUID());
        consumer.consume(new IssueTrashChanged(issue, true, UUID.randomUUID(), Instant.now()), UUID.randomUUID());

        verifyNoInteractions(index);
    }
}
