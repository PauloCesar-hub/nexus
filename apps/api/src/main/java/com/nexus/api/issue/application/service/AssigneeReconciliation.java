package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.event.AssigneeRemovedOnAccessLoss;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.project.application.event.ProjectMembershipChanged;
import com.nexus.api.project.application.event.ProjectVisibilityChanged;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * An issue must never stay assigned to someone who can no longer see its
 * project (ADR-015). Triggers: leaving the organization, being removed from a
 * project, a project turning PRIVATE. Each trigger re-asks the single source
 * of truth ({@link ProjectAccessService#canSee}) instead of duplicating the
 * visibility rules, then unassigns in one version-bumping bulk UPDATE.
 *
 * <p>Consumed from the outbox (ADR-025): runs in the relay's transaction, so
 * a failure is retried until it succeeds - no stale assignment survives a
 * crash any more.
 */
@Component
public class AssigneeReconciliation implements IntegrationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(AssigneeReconciliation.class);

    private final IssueRepository issueRepository;
    private final ProjectAccessService projectAccessService;
    private final ApplicationEventPublisher eventPublisher;

    public AssigneeReconciliation(IssueRepository issueRepository, ProjectAccessService projectAccessService,
                                  ApplicationEventPublisher eventPublisher) {
        this.issueRepository = issueRepository;
        this.projectAccessService = projectAccessService;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(MemberRemovedFromOrganization.class, ProjectMembershipChanged.class,
                ProjectVisibilityChanged.class);
    }

    /**
     * Delivered by the outbox relay (ADR-025): at least once, unordered. Every
     * branch decides from CURRENT access, so a duplicate or late delivery is a
     * no-op. Each branch stays inside the event's own tenant (ADR-022): leaving
     * organization A never touches the person's projects in organization B.
     */
    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        switch (event) {
            case MemberRemovedFromOrganization left -> {
                for (UUID projectId : issueRepository.projectIdsWithIssuesAssignedTo(left.userId())) {
                    if (projectAccessService.isInOrganization(projectId, left.organizationId())) {
                        unassignIfBlind(projectId, left.userId());
                    }
                }
            }
            case ProjectMembershipChanged changed -> {
                if (!changed.added()) {
                    unassignIfBlind(changed.projectId(), changed.userId());
                }
            }
            case ProjectVisibilityChanged changed -> {
                if ("PRIVATE".equals(changed.newVisibility())) {
                    for (UUID assignee : issueRepository.assigneesInProject(changed.projectId())) {
                        unassignIfBlind(changed.projectId(), assignee);
                    }
                }
            }
            default -> throw new IllegalArgumentException("unexpected event " + event.getClass());
        }
    }

    private void unassignIfBlind(UUID projectId, UUID userId) {
        if (!projectAccessService.canSee(projectId, userId)) {
            int changed = issueRepository.unassignUserInProject(projectId, userId);
            log.info("Unassigned user {} from {} issue(s) of project {}: lost access", userId, changed, projectId);
            if (changed > 0) {
                eventPublisher.publishEvent(new AssigneeRemovedOnAccessLoss(projectId, userId, changed, Instant.now()));
            }
        }
    }
}
