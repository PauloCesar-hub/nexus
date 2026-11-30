package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.query.IssueOverview;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.project.application.query.VisibleProject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * @param complete       false: the organization has more visible projects than an overview covers
 * @param countsByStatus every status, in workflow order, 0 included
 * @param assignedTotal  all open issues assigned to the caller; {@code assignedToMe} has the first few
 */
public record IssueOverviewResponse(boolean complete, Map<String, Long> countsByStatus, long assignedTotal,
                                    List<IssueOverviewItem> assignedToMe, List<IssueOverviewItem> recentlyUpdated) {

    static IssueOverviewResponse from(IssueOverview overview) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (IssueStatus status : IssueStatus.values()) {
            counts.put(status.name(), overview.counts().getOrDefault(status, 0L));
        }
        Map<UUID, VisibleProject> projects = overview.projects().byId();
        return new IssueOverviewResponse(overview.projects().complete(), counts, overview.assignedToMe().total(),
                IssueOverviewItem.from(overview.assignedToMe().newest(), projects),
                IssueOverviewItem.from(overview.recentlyUpdated(), projects));
    }
}
