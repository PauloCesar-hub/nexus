package com.nexus.api.ai.application.service;

import com.nexus.api.ai.domain.model.IndexTarget;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.issue.application.event.IssueImported;
import com.nexus.api.issue.application.event.IssueTrashChanged;
import com.nexus.api.issue.application.event.IssueUpdated;
import com.nexus.api.issue.application.query.IssueDirectory;
import com.nexus.api.project.application.query.ProjectDirectory;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Keeps the retrieval index's QUEUE in step with issue text (ROADMAP 10.3, ADR-054). Outbox
 * consumer: runs in the relay's transaction and only writes a row - the model is never called
 * here (it would hold the relay's transaction and connection for seconds). The vector is made
 * later by {@link IssueIndexer}, outside any transaction.
 *
 * <p>Idempotent and order-free: marking pending twice is harmless, and the indexer reads the
 * CURRENT text, so an old event can never index old text. The tenant comes from the issue's
 * project in the database, never from the event payload.
 */
@Component
public class IssueIndexConsumer implements IntegrationEventConsumer {

    private static final Set<String> TEXT_FIELDS = Set.of("title", "description");

    private final IssueEmbeddingIndex index;
    private final IssueDirectory issues;
    private final ProjectDirectory projects;
    private final EmbeddingModel embeddings;

    public IssueIndexConsumer(IssueEmbeddingIndex index, IssueDirectory issues, ProjectDirectory projects,
                              EmbeddingModel embeddings) {
        this.index = index;
        this.issues = issues;
        this.projects = projects;
        this.embeddings = embeddings;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(IssueCreated.class, IssueImported.class, IssueUpdated.class, IssueTrashChanged.class);
    }

    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        if (!embeddings.enabled()) {
            return;   // retrieval off: nothing queued; the backfill catches up when it is turned on
        }
        switch (event) {
            case IssueCreated e -> markPending(e.issueId());
            case IssueImported e -> markPending(e.issueId());
            case IssueUpdated e -> {
                if (e.changedFields().stream().anyMatch(TEXT_FIELDS::contains)) {
                    markPending(e.issueId());
                }
            }
            case IssueTrashChanged e -> {
                if (e.trashed()) {
                    index.remove(e.issueId());
                } else {
                    markPending(e.issueId());
                }
            }
            default -> throw new IllegalArgumentException("unexpected event " + event.getClass());
        }
    }

    private void markPending(UUID issueId) {
        // Current state decides: a trashed or missing issue is not queued (its restore will be).
        issues.textOf(issueId)
                .flatMap(text -> target(issueId, text.projectId()))
                .ifPresent(index::markPending);
    }

    private Optional<IndexTarget> target(UUID issueId, UUID projectId) {
        return projects.organizationIdOf(projectId)
                .map(org -> new IndexTarget(issueId, org, projectId));
    }
}
