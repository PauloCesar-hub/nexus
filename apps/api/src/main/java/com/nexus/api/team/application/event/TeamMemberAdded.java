package com.nexus.api.team.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** Someone was added to a team. Integration event (ADR-024/041): ids only. */
public record TeamMemberAdded(UUID organizationId, UUID teamId, UUID userId, Instant occurredAt) implements IntegrationEvent {
}
