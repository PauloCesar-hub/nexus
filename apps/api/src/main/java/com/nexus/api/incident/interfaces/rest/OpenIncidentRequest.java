package com.nexus.api.incident.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** {@code severity}: SEV1-SEV4, default SEV3. {@code environmentId}: optional, an environment of this project. */
public record OpenIncidentRequest(@NotNull String title, String severity, UUID environmentId) {
}
