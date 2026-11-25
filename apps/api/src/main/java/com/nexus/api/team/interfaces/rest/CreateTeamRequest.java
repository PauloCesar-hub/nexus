package com.nexus.api.team.interfaces.rest;

import jakarta.validation.constraints.NotNull;

/** {@code slug}: the stable identifier (lower-case, digits, dashes); {@code description}: optional plain text. */
public record CreateTeamRequest(@NotNull String name, @NotNull String slug, String description) {
}
