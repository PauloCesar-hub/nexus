package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.event.AssigneeRemovedOnAccessLoss;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.project.application.event.ProjectMembershipChanged;
import com.nexus.api.project.application.event.ProjectVisibilityChanged;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * An issue must never stay assigned to someone who can no longer see its
 * project (ADR-015). Triggers: leaving the organization, being removed from a
 * project, a project turning PRIVATE. Each trigger re-asks the single source
 * of truth ({@link ProjectAccessService#canSee}) instead of duplicating the
 * visibility rules, then unassigns in one version-bumping bulk UPDATE.
 *
 * <p>AFTER_COMMIT + REQUIRES_NEW (ADR-008): the triggering change is final
 * even if this fails; a stale assignment then only shows a name on an issue
 * that person cannot open. Full guarantee arrives with the Phase 5 outbox.
 */
@Component
public class AssigneeReconciliation {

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

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(MemberRemovedFromOrganization event) {
        reconcileUser(event.userId());
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ProjectMembershipChanged event) {
        if (!event.added()) {
            reconcileUser(event.userId());
        }
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ProjectVisibilityChanged event) {
        if ("PRIVATE".equals(event.newVisibility())) {
            for (UUID assignee : issueRepository.assigneesInProject(event.projectId())) {
                unassignIfBlind(event.projectId(), assignee);
            }
        }
    }

    private void reconcileUser(UUID userId) {
        for (UUID projectId : issueRepository.projectIdsWithIssuesAssignedTo(userId)) {
            unassignIfBlind(projectId, userId);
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
