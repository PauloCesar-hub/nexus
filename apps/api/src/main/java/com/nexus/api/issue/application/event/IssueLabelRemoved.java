package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A label was taken off an issue (only when it was there). Integration event (ADR-024). */
public record IssueLabelRemoved(UUID issueId, UUID labelId, Instant occurredAt) implements IntegrationEvent {
}
