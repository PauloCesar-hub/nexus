package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** ISSUE_UPDATED (ROADMAP 2.4): which detail fields changed, and who changed them. */
public record IssueUpdated(UUID issueId, List<String> changedFields, UUID changedBy, Instant occurredAt)
        implements IntegrationEvent {
}
