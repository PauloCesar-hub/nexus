package com.nexus.api.deployment.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * A person asked for a deployment (ADR-039): the command, carried by the
 * outbox to the deployment worker. Ids only - the release is read from the row.
 */
public record DeploymentRequested(UUID organizationId, UUID projectId, UUID environmentId, UUID deploymentId,
                                  Instant occurredAt) implements IntegrationEvent {
}
