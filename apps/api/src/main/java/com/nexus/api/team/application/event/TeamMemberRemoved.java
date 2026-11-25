package com.nexus.api.team.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** Someone was removed from a team (explicitly; leaving the organization cascades, ADR-041). Integration event (ADR-024/041): ids only. */
public record TeamMemberRemoved(UUID organizationId, UUID teamId, UUID userId, Instant occurredAt) implements IntegrationEvent {
}
