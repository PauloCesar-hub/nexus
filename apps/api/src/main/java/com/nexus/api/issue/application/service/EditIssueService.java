package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.event.IssueAssigned;
import com.nexus.api.issue.application.event.IssueUpdated;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issue edits (ROADMAP 2.4, ADR-015), every one a version-conditioned UPDATE
 * (ADR-002): read at the client's version, merge, write only if the row is
 * still at that version - otherwise 409 with the real current version.
 */
@Service
public class EditIssueService {

    private static final int MAX_TITLE = 255;

    private final IssueAccessService issueAccessService;
    private final ProjectAccessService projectAccessService;
    private final IssueRepository issueRepository;
    private final ApplicationEventPublisher eventPublisher;

    public EditIssueService(IssueAccessService issueAccessService, ProjectAccessService projectAccessService,
                            IssueRepository issueRepository, ApplicationEventPublisher eventPublisher) {
        this.issueAccessService = issueAccessService;
        this.projectAccessService = projectAccessService;
        this.issueRepository = issueRepository;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Partial update: a null field means "unchanged"; an empty description
     * clears it. Returns the new version (unchanged if nothing changed).
     */
    @Transactional
    public long updateDetails(UUID issueId, UUID callerId, String title, String description, String priority,
                              long expectedVersion) {
        Issue current = atVersion(issueId, callerId, expectedVersion);

        String newTitle = title == null ? current.title() : title.trim();
        if (newTitle.isEmpty() || newTitle.length() > MAX_TITLE) {
            throw new DomainValidationException("Title must be 1-" + MAX_TITLE + " characters.");
        }
        String newDescription = description == null ? current.description()
                : (description.isBlank() ? null : description);
        IssuePriority newPriority = priority == null ? current.priority() : IssuePriority.parse(priority);

        List<String> changed = new ArrayList<>();
        if (!newTitle.equals(current.title())) {
            changed.add("title");
        }
        if (!Objects.equals(newDescription, current.description())) {
            changed.add("description");
        }
        if (newPriority != current.priority()) {
            changed.add("priority");
        }
        if (changed.isEmpty()) {
            return current.version();
        }

        write(issueRepository.updateDetailsIfVersionMatches(issueId, newTitle, newDescription, newPriority,
                expectedVersion), issueId, expectedVersion);
        eventPublisher.publishEvent(new IssueUpdated(issueId, List.copyOf(changed), callerId, Instant.now()));
        return expectedVersion + 1;
    }

    /** {@code assigneeId} null = unassign. The assignee must be able to see the project. */
    @Transactional
    public long assign(UUID issueId, UUID callerId, UUID assigneeId, long expectedVersion) {
        Issue current = atVersion(issueId, callerId, expectedVersion);
        if (Objects.equals(assigneeId, current.assigneeId())) {
            return current.version();
        }
        if (assigneeId != null && !projectAccessService.canSee(current.projectId(), assigneeId)) {
            throw new InvalidAssigneeException();
        }

        write(issueRepository.updateAssigneeIfVersionMatches(issueId, assigneeId, expectedVersion),
                issueId, expectedVersion);
        eventPublisher.publishEvent(new IssueAssigned(issueId, current.assigneeId(), assigneeId, callerId,
                Instant.now()));
        return expectedVersion + 1;
    }

    /** Tenant check (404) then fail fast if the client's version is already stale (409). */
    private Issue atVersion(UUID issueId, UUID callerId, long expectedVersion) {
        Issue current = issueAccessService.getForWrite(issueId, callerId);
        if (current.version() != expectedVersion) {
            throw new IssueVersionConflictException(current.version());
        }
        return current;
    }

    private void write(boolean updated, UUID issueId, long expectedVersion) {
        if (!updated) {
            long now = issueRepository.findById(issueId).map(Issue::version).orElse(expectedVersion);
            throw new IssueVersionConflictException(now);
        }
    }
}
