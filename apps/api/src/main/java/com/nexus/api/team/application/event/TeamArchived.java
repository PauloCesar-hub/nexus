package com.nexus.api.team.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A team was archived. Integration event (ADR-024/041): ids only. */
public record TeamArchived(UUID organizationId, UUID teamId, Instant occurredAt) implements IntegrationEvent {
}
