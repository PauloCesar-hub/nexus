package com.nexus.api.project.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** Integration event (ADR-014/015): consumed by the issue context to unassign users who lose access. */
public record ProjectVisibilityChanged(UUID organizationId, UUID projectId, String oldVisibility, String newVisibility,
                                      UUID changedBy, Instant occurredAt) implements IntegrationEvent {
}
