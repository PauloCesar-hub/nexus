package com.nexus.api.deployment.domain.model;

import java.time.Instant;

/** One line of a deployment's timeline. {@code from} is null for the request itself. */
public record DeploymentTransition(DeploymentStatus from, DeploymentStatus to, Instant occurredAt) {
}
