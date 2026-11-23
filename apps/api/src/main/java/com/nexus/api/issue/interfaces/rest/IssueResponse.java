package com.nexus.api.issue.interfaces.rest;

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
        long version) {
}
