package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * ISSUE_ASSIGNED (ROADMAP 2.4). {@code newAssignee} null = unassigned.
 * System unassignments on access loss are {@link AssigneeRemovedOnAccessLoss}.
 */
public record IssueAssigned(UUID issueId, UUID oldAssignee, UUID newAssignee, UUID changedBy, Instant occurredAt)
        implements IntegrationEvent {
}
