package com.nexus.api.deployment.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An environment was archived (ADR-038). Ids and the tier (an enum NAME: integration events never carry another context's domain types, R6). */
public record EnvironmentArchived(UUID organizationId, UUID projectId, UUID environmentId, String tier,
                              Instant occurredAt) implements IntegrationEvent {
}
