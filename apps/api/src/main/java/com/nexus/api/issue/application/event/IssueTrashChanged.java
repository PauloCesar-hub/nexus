package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An issue was moved to the trash ({@code trashed}) or restored from it (ADR-017). */
public record IssueTrashChanged(UUID issueId, boolean trashed, UUID by, Instant occurredAt)
        implements IntegrationEvent {
}
