package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.domain.model.Issue;
import java.time.Instant;
import java.util.UUID;

/**
 * 'version' is not incidental: a client that wants to change status MUST
 * read it here and echo it back as ChangeIssueStatusRequest.expectedVersion.
 */
public record IssueResponse(
        UUID id,
        UUID projectId,
        String title,
        String description,
        String status,
        String priority,
        UUID assigneeId,
        UUID creatorId,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static IssueResponse from(Issue issue) {
        return new IssueResponse(
                issue.id(),
                issue.projectId(),
                issue.title(),
                issue.description(),
                issue.status().name(),
                issue.priority().name(),
                issue.assigneeId(),
                issue.creatorId(),
                issue.createdAt(),
                issue.updatedAt(),
                issue.version());
    }
}
