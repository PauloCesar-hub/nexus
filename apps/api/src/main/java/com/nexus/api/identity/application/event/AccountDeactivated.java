package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** The user deactivated their own account. Integration event (ADR-024). */
public record AccountDeactivated(UUID userId, Instant occurredAt) implements IntegrationEvent {
}
