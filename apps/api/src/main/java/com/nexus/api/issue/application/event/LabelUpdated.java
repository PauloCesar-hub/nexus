package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A project label was renamed or recoloured. Integration event (ADR-024). */
public record LabelUpdated(UUID projectId, UUID labelId, Instant occurredAt) implements IntegrationEvent {
}
