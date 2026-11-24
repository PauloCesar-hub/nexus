package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

public record CommentAdded(UUID issueId, UUID commentId, UUID authorId, Instant occurredAt)
        implements IntegrationEvent {
}
