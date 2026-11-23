package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.command.ChangeIssueStatusCommand;
import com.nexus.api.issue.domain.event.IssueStatusChanged;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changes an issue's status, honoring the caller's {@code expectedVersion}.
 *
 * <p><b>Why not rely on entity-managed {@code @Version} alone:</b> a plain
 * load-modify-save only detects races inside one persistence context. Two
 * separate HTTP requests each load the CURRENT row and update relative to
 * it, so a client holding a stale version would silently win. Instead the
 * repository runs one conditional
 * {@code UPDATE ... WHERE id = ? AND version = ?} carrying the CALLER's
 * version; zero rows affected means the caller's view was stale -> conflict.
 */
@Service
public class ChangeIssueStatusService {

    private final IssueRepository issueRepository;
    private final IssueAccessService issueAccessService;
    private final ApplicationEventPublisher eventPublisher;

    public ChangeIssueStatusService(
            IssueRepository issueRepository,
            IssueAccessService issueAccessService,
            ApplicationEventPublisher eventPublisher) {
        this.issueRepository = issueRepository;
        this.issueAccessService = issueAccessService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public ChangedIssueStatus handle(ChangeIssueStatusCommand command) {
        // Tenant check first; throws IssueAccessDeniedException (404).
        issueAccessService.getForMember(command.issueId(), command.requestingUserId());

        IssueStatus newStatus = parseStatus(command.newStatus());

        boolean updated =
                issueRepository.updateStatusIfVersionMatches(command.issueId(), newStatus, command.expectedVersion());

        if (!updated) {
            // The repository clears the persistence context on bulk update,
            // so this refetch sees the row as it is NOW (not the copy the
            // tenant check loaded) and reports the real current version.
            long currentVersion = issueRepository
                    .findById(command.issueId())
                    .map(Issue::version)
                    .orElse(command.expectedVersion());
            throw new IssueVersionConflictException(currentVersion);
        }

        eventPublisher.publishEvent(new IssueStatusChanged(command.issueId(), newStatus.name(), Instant.now()));

        return new ChangedIssueStatus(command.issueId(), newStatus.name(), command.expectedVersion() + 1);
    }

    private static IssueStatus parseStatus(String raw) {
        try {
            return IssueStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException invalid) {
            throw new DomainValidationException(
                    "Status must be one of BACKLOG, TODO, IN_PROGRESS, IN_REVIEW, DONE, CANCELLED.");
        }
    }

    public record ChangedIssueStatus(UUID issueId, String status, long version) {
    }
}
