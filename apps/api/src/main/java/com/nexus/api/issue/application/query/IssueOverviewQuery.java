package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.repository.IssueOverviewRepository;
import com.nexus.api.project.application.query.VisibleProjects;
import com.nexus.api.project.application.query.VisibleProjectsQuery;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /organizations/{id}/issue-overview} (ADR-069): issues of the projects the caller can see. */
@Service
public class IssueOverviewQuery {

    static final int MAX_ITEMS = 10;

    private final VisibleProjectsQuery visibleProjects;
    private final IssueOverviewRepository issues;

    public IssueOverviewQuery(VisibleProjectsQuery visibleProjects, IssueOverviewRepository issues) {
        this.visibleProjects = visibleProjects;
        this.issues = issues;
    }

    @Transactional(readOnly = true)
    public IssueOverview of(UUID organizationId, UUID callerId) {
        VisibleProjects projects = visibleProjects.of(organizationId, callerId);
        List<UUID> ids = projects.ids();
        return new IssueOverview(projects, issues.countByStatus(ids),
                issues.openAssignedTo(callerId, ids, MAX_ITEMS), issues.recentlyUpdated(ids, MAX_ITEMS));
    }
}
