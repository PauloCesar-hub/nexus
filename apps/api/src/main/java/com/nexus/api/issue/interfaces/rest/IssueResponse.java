package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.Label;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 'version' is not incidental: a client that wants to change status MUST
 * read it here and echo it back as ChangeIssueStatusRequest.expectedVersion.
 */
public record IssueResponse(
        UUID id,
        UUID projectId,
        int number,
        String key,
        String title,
        String description,
        String status,
        String priority,
        UUID assigneeId,
        UUID creatorId,
        Instant createdAt,
        Instant updatedAt,
        long version,
        List<LabelResponse> labels) {

    /** {@code projectKey}: the issue's project key, for the human key {@code KEY-number} (ADR-018). */
    public static IssueResponse from(Issue issue, String projectKey, List<Label> labels) {
        return new IssueResponse(
                issue.id(),
                issue.projectId(),
                issue.number(),
                projectKey + "-" + issue.number(),
                issue.title(),
                issue.description(),
                issue.status().name(),
                issue.priority().name(),
                issue.assigneeId(),
                issue.creatorId(),
                issue.createdAt(),
                issue.updatedAt(),
                issue.version(),
                labels == null ? List.of() : labels.stream().map(LabelResponse::from).toList());
    }
}
