package com.nexus.api.issue.domain.valueobject;

import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import java.util.Set;
import java.util.UUID;

/**
 * Filters for listing a project's issues. Empty sets / null assignee mean
 * "no filter". The project id is mandatory: every listing is tenant-scoped.
 */
public record IssueListFilter(UUID projectId, Set<IssueStatus> statuses, Set<IssuePriority> priorities,
                              UUID assigneeId) {

    public IssueListFilter {
        if (projectId == null) {
            throw new IllegalArgumentException("projectId is required");
        }
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
        priorities = priorities == null ? Set.of() : Set.copyOf(priorities);
    }
}
