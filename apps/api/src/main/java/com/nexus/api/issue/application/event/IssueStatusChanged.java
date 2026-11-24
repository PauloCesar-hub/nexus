package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

public record IssueStatusChanged(UUID issueId, String oldStatus, String newStatus, UUID changedBy, Instant occurredAt)
        implements IntegrationEvent {
}
