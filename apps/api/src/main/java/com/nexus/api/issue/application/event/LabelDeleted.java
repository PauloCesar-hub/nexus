package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A project label was deleted. Integration event (ADR-024). */
public record LabelDeleted(UUID projectId, UUID labelId, Instant occurredAt) implements IntegrationEvent {
}
