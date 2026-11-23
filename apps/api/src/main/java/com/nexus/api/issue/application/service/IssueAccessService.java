package com.nexus.api.issue.application.service;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Third link of the tenant chain (Issue -> Project -> Organization): resolve
 * the resource first, then confirm membership of ITS owning chain.
 */
@Service
public class IssueAccessService {

    private final IssueRepository issueRepository;
    private final ProjectAccessService projectAccessService;

    public IssueAccessService(IssueRepository issueRepository, ProjectAccessService projectAccessService) {
        this.issueRepository = issueRepository;
        this.projectAccessService = projectAccessService;
    }

    @Transactional(readOnly = true)
    public Issue getForMember(UUID issueId, UUID requestingUserId) {
        Issue issue = issueRepository.findById(issueId).orElseThrow(IssueAccessDeniedException::new);

        try {
            projectAccessService.getForMember(issue.projectId(), requestingUserId);
        } catch (ProjectAccessDeniedException notAccessible) {
            throw new IssueAccessDeniedException();
        }

        return issue;
    }
}
