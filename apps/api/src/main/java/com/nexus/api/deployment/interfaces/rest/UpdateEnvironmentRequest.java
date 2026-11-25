package com.nexus.api.deployment.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Partial update: null fields stay unchanged. {@code expectedVersion} is
 * REQUIRED (a boxed type on purpose: a missing one must be a 400, not a
 * silent "version 0").
 */
public record UpdateEnvironmentRequest(String name, String tier, @NotNull @PositiveOrZero Long expectedVersion) {
}
