package com.nexus.api.deployment.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * A deployment moved {@code from -> to} (ADR-039). Also the trigger for the
 * NEXT step: the worker runs the step of {@code to} - if the deployment is
 * still there when the event arrives. {@code failedStep} is set on failures.
 * Statuses and steps are enum NAMES: integration events never expose this context's domain
 * types to their consumers (R6).
 */
public record DeploymentStatusChanged(UUID organizationId, UUID projectId, UUID environmentId, UUID deploymentId,
                                      String from, String to, String failedStep,
                                      Instant occurredAt) implements IntegrationEvent {
}
