package com.nexus.api.issue.application.service;

import com.nexus.api.issue.application.command.ChangeIssueStatusCommand;
import com.nexus.api.issue.application.event.IssueStatusChanged;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.model.IssueStatusTransitions;
import com.nexus.api.issue.domain.repository.IssueRepository;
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
        Issue current = issueAccessService.getForWrite(command.issueId(), command.requestingUserId());

        IssueStatus newStatus = IssueStatus.parse(command.newStatus());

        // The workflow rule must judge the status AT the version the client read
        // (ADR-015). If that is not the current version, it is a conflict anyway;
        // if it is, the conditional UPDATE below guarantees nobody changed it
        // between this check and the write.
        if (current.version() != command.expectedVersion()) {
            throw new IssueVersionConflictException(current.version());
        }
        IssueStatusTransitions.check(current.status(), newStatus);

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

        eventPublisher.publishEvent(new IssueStatusChanged(command.issueId(), current.status().name(), newStatus.name(),
                command.requestingUserId(), Instant.now()));

        return new ChangedIssueStatus(command.issueId(), newStatus.name(), command.expectedVersion() + 1);
    }


    public record ChangedIssueStatus(UUID issueId, String status, long version) {
    }
}
