package com.nexus.api.issue.application.service;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
        return viewForMember(issueId, requestingUserId).issue();
    }

    /** {@link #getForMember} plus the project key, from the same project read (ROADMAP 2.9). */
    @Transactional(readOnly = true)
    public IssueView viewForMember(UUID issueId, UUID requestingUserId) {
        // A trashed issue is the same 404 as a nonexistent one (ADR-017). Non-throwing
        // visibility check, never catch-and-continue across @Transactional beans (ADR-015).
        Issue issue = issueRepository.findById(issueId)
                .filter(i -> !i.isDeleted())
                .orElseThrow(IssueAccessDeniedException::new);
        ProjectRef project = projectAccessService.visibleRef(issue.projectId(), requestingUserId)
                .orElseThrow(IssueAccessDeniedException::new);
        return new IssueView(issue, project.key());
    }

    /** Visible (404) and its project is not archived (409 project_archived): every issue CONTENT write. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Issue getForWrite(UUID issueId, UUID requestingUserId) {
        Issue issue = getForMember(issueId, requestingUserId);
        projectAccessService.requireActive(issue.projectId());
        return issue;
    }

    /**
     * A trashed issue, for project managers only (restore / trash listing):
     * 404 if it is not in the trash or its project is invisible, 403 if the
     * caller cannot manage the project.
     */
    @Transactional(readOnly = true)
    public Issue getTrashedForManager(UUID issueId, UUID requestingUserId) {
        Issue issue = issueRepository.findById(issueId)
                .filter(Issue::isDeleted)
                .orElseThrow(IssueAccessDeniedException::new);
        projectAccessService.requireManage(issue.projectId(), requestingUserId);
        return issue;
    }
}
