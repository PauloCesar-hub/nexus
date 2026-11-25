package com.nexus.api.issue.application.query;

import java.time.Instant;
import java.util.UUID;

/**
 * An issue as read-only consumers (the assistant, ADR-050) may see it. The description is
 * cut at {@link IssueSummaryQuery#MAX_DESCRIPTION} characters; trashed issues never appear.
 */
public record IssueSummary(String key, String title, String description, String status, String priority,
                           UUID assigneeId, UUID creatorId, Instant createdAt, Instant updatedAt) {
}
