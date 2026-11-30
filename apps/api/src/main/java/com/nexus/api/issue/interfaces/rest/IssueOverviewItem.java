package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.domain.model.IssueGlance;
import com.nexus.api.project.application.query.VisibleProject;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record IssueOverviewItem(UUID id, String key, String title, String status, String priority, UUID projectId,
                                String projectName, Instant updatedAt) {

    static List<IssueOverviewItem> from(List<IssueGlance> issues, Map<UUID, VisibleProject> projects) {
        return issues.stream().map(issue -> {
            VisibleProject project = projects.get(issue.projectId());
            return new IssueOverviewItem(issue.id(), project.key() + "-" + issue.number(), issue.title(),
                    issue.status().name(), issue.priority().name(), project.id(), project.name(), issue.updatedAt());
        }).toList();
    }
}
