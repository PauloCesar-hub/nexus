package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issue facts for SYSTEM consumers (ADR-029). No caller and no visibility
 * check: whoever uses it must check access for each person it acts for.
 * Trashed issues are reported as absent.
 */
@Service
public class IssueDirectory {

    private final IssueRepository issueRepository;

    public IssueDirectory(IssueRepository issueRepository) {
        this.issueRepository = issueRepository;
    }

    @Transactional(readOnly = true)
    public Optional<IssueFacts> factsOf(UUID issueId) {
        return issueRepository.findById(issueId).filter(i -> !i.isDeleted())
                .map(IssueDirectory::facts);
    }

    /** The project of an issue, trashed or not (realtime messages also announce trash/restore). */
    @Transactional(readOnly = true)
    public Optional<UUID> projectIdOf(UUID issueId) {
        return issueRepository.findById(issueId).map(Issue::projectId);
    }

    private static IssueFacts facts(Issue issue) {
        return new IssueFacts(issue.id(), issue.projectId(), issue.creatorId(), issue.assigneeId());
    }
}
