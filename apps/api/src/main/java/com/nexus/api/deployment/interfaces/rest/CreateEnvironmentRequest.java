package com.nexus.api.deployment.interfaces.rest;

import jakarta.validation.constraints.NotNull;

/** Both required. {@code tier}: DEVELOPMENT, STAGING or PRODUCTION (case-insensitive). */
public record CreateEnvironmentRequest(@NotNull String name, @NotNull String tier) {
}
