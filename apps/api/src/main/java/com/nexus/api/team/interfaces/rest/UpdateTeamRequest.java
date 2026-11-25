package com.nexus.api.team.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** Null fields stay; an empty description clears it. {@code expectedVersion} required (boxed: missing = 400). */
public record UpdateTeamRequest(String name, String description, @NotNull @PositiveOrZero Long expectedVersion) {
}
