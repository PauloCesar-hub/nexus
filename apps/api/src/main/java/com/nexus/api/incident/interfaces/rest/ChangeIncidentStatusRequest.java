package com.nexus.api.incident.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** {@code expectedVersion} is required (ADR-002): boxed, so a missing one is a 400, not "version 0". */
public record ChangeIncidentStatusRequest(@NotNull String status, @NotNull @PositiveOrZero Long expectedVersion) {
}
