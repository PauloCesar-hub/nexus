package com.nexus.api.issue.domain.event;

import java.time.Instant;
import java.util.UUID;

public record IssueCreated(UUID projectId, UUID issueId, String title, Instant occurredAt) {
}
