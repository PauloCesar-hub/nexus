package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.command.CreateIssueCommand;
import com.nexus.api.issue.domain.event.IssueCreated;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates an issue within a project. Issue trusts Project's access check,
 * which trusts Organization's - the tenant chain grows one hop per context.
 */
@Service
public class CreateIssueService {

    private final IssueRepository issueRepository;
    private final ProjectAccessService projectAccessService;
    private final ApplicationEventPublisher eventPublisher;

    public CreateIssueService(
            IssueRepository issueRepository,
            ProjectAccessService projectAccessService,
            ApplicationEventPublisher eventPublisher) {
        this.issueRepository = issueRepository;
        this.projectAccessService = projectAccessService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public CreatedIssue handle(CreateIssueCommand command) {
        // Throws ProjectAccessDeniedException (404) if the project doesn't
        // exist or the caller isn't in its organization.
        projectAccessService.getForMember(command.projectId(), command.creatorUserId());

        IssuePriority priority = parsePriority(command.priority());

        Issue saved = issueRepository.save(Issue.create(
                command.projectId(), command.title(), command.description(), priority, command.creatorUserId()));

        eventPublisher.publishEvent(new IssueCreated(saved.projectId(), saved.id(), saved.title(), Instant.now()));

        return new CreatedIssue(
                saved.id(), saved.projectId(), saved.title(), saved.status().name(), saved.priority().name(), saved.version());
    }

    private static IssuePriority parsePriority(String raw) {
        if (raw == null || raw.isBlank()) {
            return null; // Issue.create defaults to MEDIUM
        }
        try {
            return IssuePriority.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException invalid) {
            throw new DomainValidationException("Priority must be one of LOW, MEDIUM, HIGH, CRITICAL.");
        }
    }

    public record CreatedIssue(UUID id, UUID projectId, String title, String status, String priority, long version) {
    }
}
