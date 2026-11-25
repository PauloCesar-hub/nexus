package com.nexus.api.deployment.application.event;

import com.nexus.api.deployment.domain.model.EnvironmentTier;
import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An environment was archived (ADR-038). Ids and the tier only: the name is user input. */
public record EnvironmentArchived(UUID organizationId, UUID projectId, UUID environmentId, EnvironmentTier tier,
                              Instant occurredAt) implements IntegrationEvent {
}
