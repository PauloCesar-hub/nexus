package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A comment's body was edited. Integration event (ADR-024). */
public record CommentEdited(UUID issueId, UUID commentId, Instant occurredAt) implements IntegrationEvent {
}
