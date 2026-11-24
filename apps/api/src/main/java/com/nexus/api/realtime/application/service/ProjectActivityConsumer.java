package com.nexus.api.realtime.application.service;

import com.nexus.api.issue.application.event.CommentAdded;
import com.nexus.api.issue.application.event.CommentDeleted;
import com.nexus.api.issue.application.event.CommentEdited;
import com.nexus.api.issue.application.event.IssueAssigned;
import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.issue.application.event.IssueLabelAdded;
import com.nexus.api.issue.application.event.IssueLabelRemoved;
import com.nexus.api.issue.application.event.IssueStatusChanged;
import com.nexus.api.issue.application.event.IssueTrashChanged;
import com.nexus.api.issue.application.event.IssueUpdated;
import com.nexus.api.issue.application.query.IssueDirectory;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.application.realtime.RealtimePublisher;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Announces issue activity on {@code /topic/projects/{projectId}} (ROADMAP 6.1,
 * ADR-031): {@code {eventId, type, issueId, projectId, occurredAt}} - ids only;
 * clients refetch what they display. Outbox consumer: runs where the relay runs.
 */
@Component
public class ProjectActivityConsumer implements IntegrationEventConsumer {

    private final IssueDirectory issues;
    private final RealtimePublisher realtime;

    public ProjectActivityConsumer(IssueDirectory issues, RealtimePublisher realtime) {
        this.issues = issues;
        this.realtime = realtime;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(IssueCreated.class, IssueUpdated.class, IssueAssigned.class, IssueStatusChanged.class,
                IssueTrashChanged.class, CommentAdded.class, CommentEdited.class, CommentDeleted.class,
                IssueLabelAdded.class, IssueLabelRemoved.class);
    }

    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        UUID issueId = switch (event) {
            case IssueCreated e -> e.issueId();
            case IssueUpdated e -> e.issueId();
            case IssueAssigned e -> e.issueId();
            case IssueStatusChanged e -> e.issueId();
            case IssueTrashChanged e -> e.issueId();
            case CommentAdded e -> e.issueId();
            case CommentEdited e -> e.issueId();
            case CommentDeleted e -> e.issueId();
            case IssueLabelAdded e -> e.issueId();
            case IssueLabelRemoved e -> e.issueId();
            default -> throw new IllegalArgumentException("unexpected event " + event.getClass());
        };
        Optional<UUID> project = issues.projectIdOf(issueId);
        if (project.isEmpty()) {
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId.toString());
        payload.put("type", event.getClass().getSimpleName());
        payload.put("issueId", issueId.toString());
        payload.put("projectId", project.get().toString());
        payload.put("occurredAt", event.occurredAt().toString());
        realtime.toProject(project.get(), payload);
    }
}
