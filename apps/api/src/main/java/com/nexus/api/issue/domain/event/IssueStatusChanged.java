package com.nexus.api.issue.domain.event;

import java.time.Instant;
import java.util.UUID;

public record IssueStatusChanged(UUID issueId, String newStatus, Instant occurredAt) {
}
