package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * An issue was created by an import (ADR-074), labels included. NOT an {@link IssueCreated}: that
 * one notifies every project member, and an import of 1,000 issues must not send 1,000
 * notifications to each of them. {@code source} is an {@code ImportSource} name.
 */
public record IssueImported(UUID projectId, UUID issueId, String source, UUID by, Instant occurredAt)
        implements IntegrationEvent {
}
