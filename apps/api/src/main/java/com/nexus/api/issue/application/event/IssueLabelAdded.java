package com.nexus.api.issue.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A label was put on an issue (only when it was not there yet). Integration event (ADR-024). */
public record IssueLabelAdded(UUID issueId, UUID labelId, Instant occurredAt) implements IntegrationEvent {
}
