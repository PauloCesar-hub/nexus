package com.nexus.api.deployment.domain.model;

import java.time.Instant;
import java.util.UUID;

/** One line of a deployment overview. */
public record DeploymentGlance(UUID id, UUID projectId, UUID environmentId, String environmentName, String release,
                               DeploymentStatus status, Instant createdAt) {
}
