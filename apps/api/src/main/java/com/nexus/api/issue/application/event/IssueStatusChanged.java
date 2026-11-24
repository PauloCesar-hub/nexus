package com.nexus.api.issue.application.event;

import java.time.Instant;
import java.util.UUID;

public record IssueStatusChanged(UUID issueId, String oldStatus, String newStatus, UUID changedBy, Instant occurredAt) {
}
