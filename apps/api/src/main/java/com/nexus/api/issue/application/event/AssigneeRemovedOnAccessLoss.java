package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** The system unassigned {@code userId} from {@code issueCount} issues of a project they can no longer see. */
public record AssigneeRemovedOnAccessLoss(UUID projectId, UUID userId, int issueCount, Instant occurredAt)
        implements IntegrationEvent {
}
