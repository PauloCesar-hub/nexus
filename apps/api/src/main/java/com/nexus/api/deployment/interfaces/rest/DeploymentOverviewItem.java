package com.nexus.api.deployment.interfaces.rest;

import java.time.Instant;
import java.util.UUID;

public record DeploymentOverviewItem(UUID id, String release, String status, UUID environmentId,
                                     String environmentName, UUID projectId, String projectName, Instant createdAt) {
}
