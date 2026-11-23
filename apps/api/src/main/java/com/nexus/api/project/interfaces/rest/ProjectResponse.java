package com.nexus.api.project.interfaces.rest;

import java.time.Instant;
import java.util.UUID;

public record ProjectResponse(
        UUID id, UUID organizationId, String name, String key, String description, Instant createdAt) {
}
