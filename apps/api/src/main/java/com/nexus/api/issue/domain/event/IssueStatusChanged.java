package com.nexus.api.issue.domain.event;

import java.time.Instant;
import java.util.UUID;

public record IssueStatusChanged(UUID issueId, String oldStatus, String newStatus, UUID changedBy, Instant occurredAt) {
}
