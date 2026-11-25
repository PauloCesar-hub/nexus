package com.nexus.api.deployment.application.service;

import com.nexus.api.deployment.domain.model.EnvironmentTier;
import java.util.UUID;

/**
 * What an executor needs to run a step. {@code rollbackRelease} is the release
 * a ROLLBACK restores (null for the other steps).
 */
public record DeploymentTask(UUID deploymentId, UUID projectId, UUID environmentId, String environmentName,
                             EnvironmentTier tier, String release, String rollbackRelease) {
}
