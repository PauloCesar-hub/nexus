package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.event.IssueTrashChanged;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issue trash (ROADMAP 2.6, ADR-017): project managers move issues to the
 * trash and restore them. Both are version-conditioned (ADR-002), so a
 * manager never trashes an issue someone changed a moment ago, and an
 * in-flight edit of a trashed issue gets a conflict. Content of an archived
 * project is frozen: neither operation is allowed there (409 project_archived).
 */
@Service
public class IssueTrashService {

    private final IssueAccessService issueAccessService;
    private final ProjectAccessService projectAccessService;
    private final IssueRepository issueRepository;
    private final ApplicationEventPublisher eventPublisher;

    public IssueTrashService(IssueAccessService issueAccessService, ProjectAccessService projectAccessService,
                             IssueRepository issueRepository, ApplicationEventPublisher eventPublisher) {
        this.issueAccessService = issueAccessService;
        this.projectAccessService = projectAccessService;
        this.issueRepository = issueRepository;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public void trash(UUID issueId, UUID callerId, long expectedVersion) {
        Issue issue = issueAccessService.getForWrite(issueId, callerId);
        projectAccessService.requireManage(issue.projectId(), callerId);
        requireVersion(issue, expectedVersion);
        if (!issueRepository.trashIfVersionMatches(issueId, callerId, expectedVersion)) {
            throw conflict(issueId, expectedVersion);
        }
        eventPublisher.publishEvent(new IssueTrashChanged(issueId, true, callerId, Instant.now()));
    }

    @Transactional
    public void restore(UUID issueId, UUID callerId, long expectedVersion) {
        Issue issue = issueAccessService.getTrashedForManager(issueId, callerId);
        projectAccessService.requireActive(issue.projectId());
        requireVersion(issue, expectedVersion);
        if (!issueRepository.restoreIfVersionMatches(issueId, expectedVersion)) {
            throw conflict(issueId, expectedVersion);
        }
        eventPublisher.publishEvent(new IssueTrashChanged(issueId, false, callerId, Instant.now()));
    }

    private static void requireVersion(Issue issue, long expectedVersion) {
        if (issue.version() != expectedVersion) {
            throw new IssueVersionConflictException(issue.version());
        }
    }

    private IssueVersionConflictException conflict(UUID issueId, long expectedVersion) {
        return new IssueVersionConflictException(
                issueRepository.findById(issueId).map(Issue::version).orElse(expectedVersion));
    }
}
