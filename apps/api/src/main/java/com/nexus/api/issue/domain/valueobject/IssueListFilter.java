package com.nexus.api.issue.domain.valueobject;

import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Set;
import java.util.UUID;

/**
 * Filters for listing a project's issues. Empty sets / null assignee mean
 * "no filter". The project id is mandatory: every listing is tenant-scoped.
 */
public record IssueListFilter(UUID projectId, Set<IssueStatus> statuses, Set<IssuePriority> priorities,
                              UUID assigneeId, String text) {

    /** Longest accepted search text (ADR-053). */
    public static final int MAX_TEXT = 200;

    public IssueListFilter {
        if (projectId == null) {
            throw new IllegalArgumentException("projectId is required");
        }
        text = validText(text);
        statuses = statuses == null ? Set.of() : Set.copyOf(statuses);
        priorities = priorities == null ? Set.of() : Set.copyOf(priorities);
    }

    public IssueListFilter(UUID projectId, Set<IssueStatus> statuses, Set<IssuePriority> priorities,
                           UUID assigneeId) {
        this(projectId, statuses, priorities, assigneeId, null);
    }

    /** Stripped; null when absent or blank; at most {@link #MAX_TEXT} characters (never echoed). */
    public static String validText(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String stripped = raw.strip();
        if (stripped.length() > MAX_TEXT) {
            throw new DomainValidationException("Search text must be at most " + MAX_TEXT + " characters.");
        }
        return stripped;
    }
}
