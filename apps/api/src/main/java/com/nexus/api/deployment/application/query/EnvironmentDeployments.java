package com.nexus.api.deployment.application.query;

import java.util.List;
import java.util.UUID;

/** An active environment and its most recent deployments, newest first. */
public record EnvironmentDeployments(UUID environmentId, String name, String tier,
                                     List<DeploymentSummary> deployments) {
}
