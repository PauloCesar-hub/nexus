package com.nexus.api.issue.application.event;

import java.time.Instant;
import java.util.UUID;

public record IssueCreated(UUID projectId, UUID issueId, String title, Instant occurredAt) {
}
