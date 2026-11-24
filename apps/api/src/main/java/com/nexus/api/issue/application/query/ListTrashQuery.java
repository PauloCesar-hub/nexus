package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /projects/{id}/issues/trash}: project managers only, most recently trashed first (ADR-017). */
@Service
public class ListTrashQuery {

    private final ProjectAccessService projectAccessService;
    private final IssueRepository issueRepository;

    public ListTrashQuery(ProjectAccessService projectAccessService, IssueRepository issueRepository) {
        this.projectAccessService = projectAccessService;
        this.issueRepository = issueRepository;
    }

    @Transactional(readOnly = true)
    public Slice<Issue> list(UUID projectId, UUID callerId, Integer requestedLimit, String cursor) {
        projectAccessService.requireManage(projectId, callerId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("trash", projectId);
        Keyset after = Pagination.decode(cursor, fingerprint);
        return Pagination.slice(issueRepository.findTrashPage(projectId, after, limit + 1), limit,
                i -> new Keyset(i.deletedAt(), i.id()), fingerprint);
    }
}
