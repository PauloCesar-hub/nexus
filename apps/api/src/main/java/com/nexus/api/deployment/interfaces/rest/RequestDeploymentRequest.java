package com.nexus.api.deployment.interfaces.rest;

import jakarta.validation.constraints.NotNull;

/** {@code release}: what to deploy, e.g. {@code 1.4.2} or a commit hash. */
public record RequestDeploymentRequest(@NotNull String release) {
}
